"""Publish only static map files. Switch index.html after verifying the immutable build over HTTPS."""
import argparse
import concurrent.futures
import ftplib
import io
import re
import secrets
import time
import urllib.parse
import urllib.request

import deploy_api as api

REMOTE = "/map"
DIST = api.ROOT / "server/map/dist"
BUILD = re.compile(rb'<base href="\./([a-f0-9]{12})/"\s*/?>')
ALLOWED = {
    "A-lite.glb", "B-lite.glb", "C-lite.glb", "detail.js", "cinematic.js",
    "sky.hdr", "basis_transcoder.wasm", "basis_transcoder.js",
    "outdoor.json", "landscape.js", "grass_detail.jpg", "leaf_cluster.png", "asphalt_diff.jpg",
    "map.css", "map.js", "mark.svg", "plan.js", "scene.js", "router.js", "campus.json",
    "A.glb", "B.glb", "C.glb", "three.js", "OrbitControls.js", "GLTFLoader.js",
    "BufferGeometryUtils.js", "DRACOLoader.js", "draco_decoder.wasm", "draco_wasm_wrapper.js", "LICENSE.txt",
}


def publish(ftp, target, raw):
    temp = target + "." + secrets.token_hex(5) + ".tmp"
    ftp.storbinary("STOR " + temp, io.BytesIO(raw), blocksize=65536)
    ftp.rename(temp, target)


def verify(url, raw):
    for attempt in range(3):
        try:
            req = urllib.request.Request(url, headers={"Cache-Control": "no-cache", "Accept-Encoding": "identity"})
            with urllib.request.urlopen(req, timeout=30) as response:
                if response.status != 200 or response.read() != raw:
                    raise ValueError("content mismatch")
            return
        except (OSError, ValueError) as exc:
            if attempt == 2:
                raise RuntimeError(f"HTTPS verification failed at {url}: {exc}") from None
            time.sleep(2)


def deploy(check_only):
    env = api.load_env(api.ENV_FILE)
    site = urllib.parse.urlsplit(api.to_ascii_url(env["SITE_BASE_URL"]))
    if site.scheme != "https":
        raise RuntimeError("Expected an HTTPS site")
    base = f"https://{site.netloc}{REMOTE}/"
    index = (DIST / "index.html").read_bytes()
    version = BUILD.search(index)[1].decode()
    folder = DIST / version
    if {p.name for p in folder.iterdir()} != ALLOWED:
        raise RuntimeError("Unexpected map files, rebuild the site")
    assets = {f"{version}/{name}": (folder / name).read_bytes() for name in sorted(ALLOWED)}
    if assets[version + "/campus.json"] != (api.ROOT / "app/src/main/assets/campus_map.json").read_bytes():
        raise RuntimeError("Web and Android datasets differ, rebuild the site")
    print(f"Verifying {base} build {version}", flush=True)
    if not check_only:
        with api.open_ftp(env) as ftp:
            api.ensure_remote_dir(ftp, REMOTE + "/" + version)
            ftp.cwd(REMOTE)
            for filename, raw in assets.items():
                publish(ftp, filename, raw)
                print(f"Uploaded {filename}", flush=True)
    with concurrent.futures.ThreadPoolExecutor(max_workers=4) as pool:
        list(pool.map(lambda name: verify(base + name, assets[name]), assets))
    if not check_only:
        with api.open_ftp(env) as ftp:
            ftp.cwd(REMOTE)
            old = io.BytesIO()
            if "index.html" in [name.split("/")[-1] for name in ftp.nlst()]:
                ftp.retrbinary("RETR index.html", old.write)
                match = BUILD.search(old.getvalue())
                if not match:
                    raise RuntimeError("Unrecognized /map/index.html, leaving it unchanged")
                backups = api.ROOT / ".local/map-backup"
                backups.mkdir(parents=True, exist_ok=True)
                (backups / (match[1].decode() + ".html")).write_bytes(old.getvalue())
            if old.getvalue() != index:
                publish(ftp, "index.html", index)
                try:
                    verify(base + "?build=" + version, index)
                except Exception:
                    if old.getvalue():
                        publish(ftp, "index.html", old.getvalue())
                    raise
    verify(base, index)
    print(f"OK {base} ({len(assets)} assets and index verified)")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--verify-only", action="store_true")
    args = parser.parse_args()
    try:
        deploy(args.verify_only)
    except ftplib.all_errors as error:
        raise SystemExit(f"Transfer interrupted: {type(error).__name__} {str(error)[:3]}") from None
