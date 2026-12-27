"""Build one offline dataset, parity fixtures and a versioned static /map/ site."""
import argparse
import hashlib
import itertools
import json
import math
import random
import struct
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
WEB = ROOT / "server/map"
DIST = WEB / "dist"
ASSET = ROOT / "app/src/main/assets/campus_map.json"
FIXTURES = ROOT / "app/src/test/resources/campus_routes.json"
NAMES = {"A": "基础教学楼", "B": "一教", "C": "二教"}
FALLBACK = {"toilet": "卫生间", "office": "办公室", "lecture_hall": "报告厅",
            "hall": "过厅", "lobby": "门厅", "lab": "实验室"}


def compact(obj):
    return json.dumps(obj, ensure_ascii=False, separators=(",", ":")).encode()


def build_data(twin):
    sys.path.insert(0, str(twin / "backend"))
    from app.graph.checks import run_all_checks
    from app.graph.nearest import entrance_label
    from app.graph.route import edge_time_s, shortest_route

    result = run_all_checks(twin / "datasets/campus")
    if not result.ok:
        raise ValueError(result.issues[:5])
    campus, g = result.data, result.navgraph.graph
    if campus.outdoor or campus.campus["data_status"] != "desensitized_real":
        raise ValueError("This export is for the reviewed indoor dataset without outdoor.json.")
    buildings, floors, nodes, edges, cases = {}, {}, [], [], []
    indexes = {key: i for i, key in enumerate(g)}
    for key, n in g.nodes(data=True):
        nodes.append(dict(p=[round(x, 2) for x in n["pos"]], f=n["floor_id"] or ""))
        if n["kind"] == "entrance":
            nodes[-1].update(id=n["ref"], kind="exit", name=entrance_label(n["ref"]).split("楼")[-1])
        if n["kind"] == "elevator_access":
            nodes[-1].update(id=key, kind="elevator",
                             name="西侧电梯" if n["ref"].endswith("1") else "东侧电梯")
    for b in campus.buildings:
        bid = b.building["building_id"]
        place = b.building["placement"]
        ox, oy = place["origin"]
        theta = math.radians(place["rotation_deg"])

        def world(x, y):
            return [round(ox + x * math.cos(theta) - y * math.sin(theta), 2),
                    round(oy + x * math.sin(theta) + y * math.cos(theta), 2)]

        buildings[bid] = dict(name=NAMES[bid], origin=[ox, oy], angle=theta, count=len(b.floors),
                              ring=[world(*pt) for pt in b.building["footprint"]])
        for floor in b.floors:
            shapes = []
            for space in floor["spaces"]:
                sid, kind = space["id"], space["kind"]
                if kind == "void":
                    continue
                label = space.get("label", FALLBACK.get(kind, ""))
                if kind == "stair" and not label:
                    label = "楼梯" + sid.split("-S")[-1]
                shape = dict(kind=kind, p=[world(*xy) for xy in space["polygon"]])
                if label and kind != "corridor":
                    shape["name"] = label
                index = indexes.get(sid + "#a")
                if kind in ("stair", "elevator"):
                    shape["via"] = space["connector_id"]
                    if kind == "elevator":
                        shape["node"] = indexes[space["connector_id"] + "@" + floor["floor_id"]]
                elif index is not None:
                    shape["node"] = index
                    nodes[index].update(id=sid, kind=kind, name=label or sid)
                    for src, dst in (("recommended_connector", "via"), ("label_inferred", "inferred"),
                                     ("function", "fn")):
                        if space.get(src):
                            nodes[index][dst] = space[src]
                shapes.append(shape)
            floors[floor["floor_id"]] = shapes
        ids = [n["id"] for n in nodes if n["f"].startswith(bid) and n.get("kind")
               and n["kind"] not in ("exit", "elevator")]
        rng = random.Random(2026 + ord(bid))
        for _ in range(40):
            src, dst = rng.sample(ids, 2)
            for signs in (True, False):
                route = shortest_route(g, src, dst, follow_signage=signs)
                cases.append(dict(src=src, dst=dst, signs=signs, m=route.length_m, s=route.est_time_s,
                                  levels=route.floors_changed, hints=[h["message"] for h in route.hints]))
    for _, _, e in g.edges(data=True):
        # Preserve orientation and the original cost model, including asymmetric stair speeds.
        edge = dict(a=indexes[e["src"]], b=indexes[e["dst"]], m=e["length_m"],
                    s=round(edge_time_s(e, forward=True), 8))
        if e["type"] in ("stair", "elevator"):
            edge.update(kind=e["type"], back=round(edge_time_s(e, forward=False), 8),
                        via=e["source_ref"], name=e["label"])
        edges.append(edge)
    # Only public exterior gates. A courtyard door is not a way out to another building.
    exits = {b: [i for i, n in enumerate(nodes) if n.get("kind") == "exit" and n["f"].startswith(b)
                 and "-ENTC" not in n["id"]] for b in buildings}
    for x, y in itertools.combinations(buildings, 2):
        dist, a, b = min((math.dist(nodes[i]["p"], nodes[j]["p"]), i, j)
                         for i in exits[x] for j in exits[y])
        m = round(dist * 1.15, 2)
        edges.append(dict(a=a, b=b, m=m, kind="estimate", s=round(m / 1.34, 8)))
    print(f"{len(nodes)} nodes, {len(edges)} edges, {len(floors)} floors, {len(cases)} reference routes")
    return compact(dict(buildings=buildings, floors=floors, nodes=nodes, edges=edges)), compact(cases)


def padded(data, pad=b"\0"):
    return data + pad * (-len(data) % 4)


def strip_glb(path):
    raw = path.read_bytes()
    magic, version, size, length, kind = struct.unpack_from("<4sIII4s", raw)
    if (magic, version, size, kind) != (b"glTF", 2, len(raw), b"JSON"):
        raise ValueError(path)
    doc = json.loads(raw[20:20 + length])
    source = raw[28 + length:]
    images = {i["bufferView"] for i in doc.pop("images")}
    doc.pop("textures")
    doc.pop("samplers", None)
    for key in ("extensionsUsed", "extensionsRequired"):
        if key in doc:
            doc[key] = [k for k in doc[key] if k not in ("KHR_texture_basisu", "KHR_materials_clearcoat")]
    # Linear RGB. Keep architectural details legible on low power mobile GPUs.
    palette = {"floor": [.74, .80, .78], "floor_hall": [.67, .76, .72],
               "ceiling_tile": [.88, .9, .87], "wall_exterior": [.91, .93, .96],
               "roof": [.6, .65, .71], "wall_courtyard": [.84, .87, .9],
               "wall_interior": [.93, .91, .84], "stair_tread": [.25, .45, .4],
               "door_leaf": [.40, .24, .13], "door": [.37, .21, .12], "stone_cream": [.88, .89, .91]}
    for mat in doc["materials"]:
        name = mat["name"].removeprefix("M_")
        color = mat.get("pbrMetallicRoughness", {}).get("baseColorFactor", [.65, .65, .62, 1])
        if "glass" in name:
            color = [.086, .19, .34, .91]
        elif name in palette:
            color = palette[name] + [1]
        props = dict(baseColorFactor=color, metallicFactor=.03, roughnessFactor=.72)
        mat.clear()
        mat.update(name=name, pbrMetallicRoughness=props, doubleSided=True)
        if color[-1] < 1:
            mat["alphaMode"] = "BLEND"
    views, mapping, buf = [], {}, bytearray()
    for i, v in enumerate(doc["bufferViews"]):
        if i in images:
            continue
        mapping[i] = len(views)
        offset = v.get("byteOffset", 0)
        views.append({**v, "byteOffset": len(buf)})
        buf.extend(padded(source[offset:offset + v["byteLength"]]))
    doc["bufferViews"] = views
    doc["buffers"] = [{"byteLength": len(buf)}]

    def remap(item):
        if isinstance(item, dict):
            for key, val in item.items():
                if key == "bufferView":
                    item[key] = mapping[val]
                else:
                    remap(val)
        elif isinstance(item, list):
            for val in item:
                remap(val)

    remap(doc)
    header = padded(compact(doc), b" ")
    return (struct.pack("<4sIII4s", magic, version, 28 + len(buf) + len(header), len(header), kind)
            + header + struct.pack("<I4s", len(buf), b"BIN\0") + buf)


def has_complete_twin(twin):
    needed = [
        twin / "frontend/src/scene",
        twin / "frontend/public/hdri/kloofendal_48d_partly_cloudy_puresky_1k.hdr",
        *(twin / "frontend/public/site" / n for n in ("grass_detail.jpg", "leaf_cluster.png", "asphalt_diff.jpg")),
        *(twin / f"frontend/public/models/campus/{bid}.glb" for bid in NAMES),
    ]
    return all(p.exists() for p in needed)


def default_dist_snapshot():
    baseline = DIST / "73128366068c"
    if baseline.is_dir():
        return baseline
    candidates = sorted(
        (p for p in DIST.iterdir() if p.is_dir() and (p / "landscape.js").is_file() and (p / "C.glb").is_file()),
        key=lambda p: p.stat().st_mtime,
        reverse=True,
    )
    return candidates[0] if candidates else None


def build_site(twin, data, from_dist=None):
    three = WEB / "node_modules/three"
    if not three.is_dir():
        raise SystemExit("Run npm ci --prefix server/map")
    use_twin = has_complete_twin(twin) and from_dist is None
    bundle_source = twin if use_twin else (from_dist or default_dist_snapshot())
    if bundle_source is None or not bundle_source.is_dir():
        raise SystemExit(f"Missing complete twin repo ({twin}) and no --from-dist snapshot found")
    files = {"campus.json": data}
    files["outdoor.json"] = (WEB / "outdoor.json").read_bytes()
    for entry in ["landscape.js", "detail.js", "cinematic.js"]:
        files[entry] = subprocess.check_output(["node", "bundle.mjs", str(bundle_source), entry], cwd=WEB)
    if use_twin:
        files["sky.hdr"] = (twin / "frontend/public/hdri/kloofendal_48d_partly_cloudy_puresky_1k.hdr").read_bytes()
        for texture in ["grass_detail.jpg", "leaf_cluster.png", "asphalt_diff.jpg"]:
            files[texture] = (twin / "frontend/public/site" / texture).read_bytes()
        for bid in NAMES:
            source = twin / f"frontend/public/models/campus/{bid}.glb"
            files[bid + ".glb"] = source.read_bytes()
            files[bid + "-lite.glb"] = strip_glb(source)
    else:
        print(f"Using static assets and twin-scene runtime from {bundle_source}")
        files["sky.hdr"] = (bundle_source / "sky.hdr").read_bytes()
        for texture in ["grass_detail.jpg", "leaf_cluster.png", "asphalt_diff.jpg"]:
            files[texture] = (bundle_source / texture).read_bytes()
        for bid in NAMES:
            files[bid + ".glb"] = (bundle_source / f"{bid}.glb").read_bytes()
            files[bid + "-lite.glb"] = (bundle_source / f"{bid}-lite.glb").read_bytes()
    files["three.js"] = (three / "build/three.module.min.js").read_bytes()
    notices = (ROOT / "docs/THIRD_PARTY_NOTICES.md").read_text(encoding="utf-8")
    apache = notices.split("## Apache License 2.0", 1)[1].split("\nXuexitong-mcp:", 1)[0]
    files["LICENSE.txt"] = ("Three.js\n" + (three / "LICENSE").read_text(encoding="utf-8") +
                            "\nDraco decoder · Google Draco Authors, Basis Universal · Binomial LLC\n" + apache +
                            "\npostprocessing\n" + (three.parent / "postprocessing/LICENSE.md").read_text(encoding="utf-8") +
                            "\nn8ao\n" + (three.parent / "n8ao/LICENSE").read_text(encoding="utf-8") +
                            "\nCC0 sky · Poly Haven kloofendal_48d_partly_cloudy_puresky (Greg Zaal, Jarod Guest)\n"
                            "\nOutdoor data (outdoor.json) © OpenStreetMap contributors · ODbL 1.0\n"
                            "https://www.openstreetmap.org/copyright\n"
                            "CC0 textures · Poly Haven grass_ground (Charlotte Baglioni), "
                            "clean_asphalt (Dimitrios Savva), ambientCG Leaf001\n").encode()
    jsm = three / "examples/jsm"
    for decoder in ["basis_transcoder.wasm", "basis_transcoder.js"]:
        files[decoder] = (jsm / "libs/basis" / decoder).read_bytes()
    for module in ["controls/OrbitControls", "loaders/DRACOLoader", "loaders/GLTFLoader", "utils/BufferGeometryUtils"]:
        src = (jsm / f"{module}.js").read_text(encoding="utf-8")
        files[module.split("/")[-1] + ".js"] = src.replace("'three'", "'./three.js'").replace(
            "../utils/BufferGeometryUtils.js", "./BufferGeometryUtils.js").encode()
    for decoder in ["draco_decoder.wasm", "draco_wasm_wrapper.js"]:
        files[decoder] = (jsm / "libs/draco/gltf" / decoder).read_bytes()
    for name in ["map.css", "map.js", "router.js", "plan.js", "scene.js", "mark.svg"]:
        files[name] = (WEB / name).read_bytes()
    html = (WEB / "index.html").read_bytes()
    digest = hashlib.sha256(html + b"".join(files.values())).hexdigest()[:12]
    target = DIST / digest
    target.mkdir(parents=True, exist_ok=True)
    for name, content in files.items():
        (target / name).write_bytes(content)
    (DIST / "index.html").write_bytes(html.replace(b"__BUILD__", digest.encode()))
    print(f"{target.name}  {sum(map(len,files.values()))/1048576:.2f} MiB")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--twin", type=Path, default=ROOT.parent / "campus-twin-main/campus-twin-main")
    parser.add_argument("--from-dist", type=Path, default=None)
    parser.add_argument("--data-only", action="store_true")
    parser.add_argument("--site-only", action="store_true")
    args = parser.parse_args()
    source = args.twin.resolve()
    from_dist = args.from_dist.resolve() if args.from_dist else None
    if not args.site_only:
        asset, cases = build_data(source)
        ASSET.write_bytes(asset)
        FIXTURES.parent.mkdir(parents=True, exist_ok=True)
        FIXTURES.write_bytes(cases)
    if not args.data_only:
        build_site(source, ASSET.read_bytes(), from_dist=from_dist)
