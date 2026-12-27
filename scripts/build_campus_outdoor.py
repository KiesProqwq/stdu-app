"""Regenerate the optional ODbL scenery layer from a local OSM XML export. No network I/O."""
import argparse
import json
import math
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

from shapely import LineString, Polygon, polygonize, union_all
from shapely.affinity import rotate, translate

ROOT = Path(__file__).resolve().parents[1]


def points(coords):
    return [[round(x, 2), round(y, 2)] for x, y in coords]


def model_ring(twin, code):
    source = twin / f"datasets/campus/buildings/{code}/building.json"
    b = json.loads(source.read_text(encoding="utf-8"))
    placement = b["placement"]
    return translate(rotate(Polygon(b["footprint"]), placement["rotation_deg"], origin=(0, 0)),
                     *placement["origin"])


def lines(geom):
    if isinstance(geom, LineString) and geom.length > .5:
        yield geom
    for part in getattr(geom, "geoms", []):
        yield from lines(part)


def build(path, twin):
    sys.path.insert(0, str(twin / "backend"))
    from app.osm import mapping
    from app.osm.importer import Origin, import_osm
    from app.osm.parse import parse_osm
    from app.osm.projection import LocalFrame

    # The university boundary is a relation made up of open ways, not a single tagged ring.
    xml = ET.parse(path)
    data = parse_osm(path)
    campus, = [relation for r, relation in zip(xml.iter("relation"), data.relations, strict=True)
               if r.find("tag[@v='石家庄铁道大学']") is not None and r.find("tag[@v='university']") is not None]
    parts = [LineString([data.nodes[i] for i in data.ways[k].refs]) for k in campus.outer]
    clip, = polygonize(parts).geoms
    labels = {int(w.get("id")): w.find("tag[@k='name']").get("v") for w in xml.iter("way")
              if w.find("tag[@k='name']") is not None}
    anchor, = [way for k, way in data.ways.items() if labels.get(k) == "基础教学楼"
               and "building" in way.tags and clip.contains(Polygon([data.nodes[i] for i in way.refs]))]
    frame = LocalFrame(*data.nodes[anchor.refs[0]])
    rect = Polygon([frame.to_local(*data.nodes[i]) for i in anchor.refs]).minimum_rotated_rectangle
    p = list(rect.exterior.coords)
    a, b = max(zip(p, p[1:]), key=lambda pair: math.dist(*pair))
    angle = 90 - (math.degrees(math.atan2(b[1] - a[1], b[0] - a[0])) + 90) % 180
    frame = LocalFrame(frame.lat0, frame.lon0, angle)
    result = import_osm(path, origin=Origin(frame.lat0, frame.lon0, angle, list(clip.exterior.coords)))
    out = result.outdoor
    models = {k: model_ring(twin, k) for k in "ABC"}
    context = out["context_buildings"]
    by_name = {labels.get(result.idmap[b["id"]]): b for b in context}
    center = Polygon(by_name["基础教学楼"]["footprint"]).centroid
    offset = (models["A"].centroid.x - center.x, models["A"].centroid.y - center.y)

    def shifted(ring):
        return points((x + offset[0], y + offset[1]) for x, y in ring)

    def local(coords):
        return shifted(frame.to_local(*pt) for pt in coords)

    for b in context:
        b["footprint"] = shifted(b["footprint"])
    for code, name in zip("ABC", ["基础教学楼", "一教", "二教"]):
        match = by_name[name]
        error = models[code].centroid.distance(Polygon(match["footprint"]).centroid)
        if error > 2:
            raise ValueError(f"{code} centroid mismatch: {error:.2f} m, check alignment")
        print(f"{code} center offset: {error:.2f} m")
        context.remove(match)
    for area in out["areas"]:
        area["polygon"] = shifted(area["polygon"])
    out["boundary"] = local(list(clip.exterior.coords)[:-1])
    boundary = Polygon(out["boundary"])
    occupied = union_all([*models.values(), *(Polygon(b["footprint"]) for b in context)])
    # Keep disconnected campus paths and internal residential streets for *display* only.
    # The routing importer deliberately drops these from its main connected component.
    ways = []
    for way in data.ways.values():
        kind, _ = mapping.way_kind(way.tags)
        if way.tags.get("highway") == "residential" and way.tags.get("access") not in ("no", "private"):
            kind = "service_road"
        if not kind or len(way.refs) < 2:
            continue
        geom = LineString(local(data.nodes[i] for i in way.refs)).intersection(boundary).difference(occupied)
        for line in lines(geom):
            item = dict(id=f"W-{len(ways)+1:03}", kind=kind, coords=points(line.coords))
            width = mapping.way_width(way.tags)
            if width:
                item["width_m"] = width
            ways.append(item)
    out["ways"] = ways
    out["provenance"].update(tool="campus-twin + build_campus_outdoor.py", use="scenery_only")
    print(f"{len(context)} context buildings, {len(ways)} ways, {len(out['areas'])} areas")
    return out


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("osm", type=Path)
    parser.add_argument("--twin", type=Path, default=ROOT.parent / "campus-twin-main/campus-twin-main")
    args = parser.parse_args()
    data = build(args.osm, args.twin.resolve())
    (ROOT / "server/map/outdoor.json").write_bytes(
        json.dumps(data, ensure_ascii=False, separators=(",", ":")).encode())
