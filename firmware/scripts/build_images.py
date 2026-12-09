#!/usr/bin/env python3
"""Build every (firmware, board) image listed in images.json for a release.

Usage: build_images.py --version 2.72.0 --out DIR
Writes merged images plus firmware-manifest.json into DIR. Run inside the
firmware toolchain (idf.py, esptool and cargo on PATH), from any directory.
"""
import argparse
import hashlib
import json
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
DEFAULT_BOARD = "xiao-esp32c5"
DEFAULT_FIRMWARE = "cits-to-go"
MANIFEST_NAME = "firmware-manifest.json"
SCHEMA = 1


def image_file_name(firmware, board, version):
    """The XIAO standard image keeps its historical name so installed apps still find it."""
    if firmware == DEFAULT_FIRMWARE and board == DEFAULT_BOARD:
        return f"CITS-to-go-firmware-v{version}.bin"
    parts = [] if firmware == DEFAULT_FIRMWARE else [firmware]
    return "-".join(["CITS-to-go-firmware", *parts, board]) + f"-v{version}.bin"


def plan(catalog, version):
    """Expands the catalog into build jobs and checks it refers only to known boards."""
    boards = {b["id"]: b for b in catalog["boards"]}
    jobs = []
    for firmware in catalog["firmwares"]:
        for board_id in firmware["boards"]:
            if board_id not in boards:
                raise SystemExit(f"{firmware['id']} lists unknown board {board_id}")
            jobs.append({"firmware": firmware, "board": boards[board_id],
                         "file": image_file_name(firmware["id"], board_id, version)})
    names = [job["file"] for job in jobs]
    if len(set(names)) != len(names):
        raise SystemExit("Duplicate image file names in images.json")
    return jobs


def fragments(job):
    result = [ROOT / "boards" / f"{job['board']['id']}.defaults"]
    if job["firmware"].get("sdkconfig"):
        result.append(ROOT / job["firmware"]["sdkconfig"])
    return result


def expected_settings(files):
    """Every non-empty fragment line must show up verbatim in the generated sdkconfig."""
    lines = []
    for path in files:
        for line in path.read_text().splitlines():
            line = line.strip()
            if line.startswith("CONFIG_") or line.startswith("# CONFIG_"):
                lines.append(line)
    return lines


def check_sdkconfig(sdkconfig, files):
    actual = set(sdkconfig.read_text().splitlines())
    missing = [line for line in expected_settings(files) if line not in actual]
    if missing:
        raise SystemExit(f"{sdkconfig} ignored board settings: {missing}")


def build(job, out):
    board, firmware = job["board"]["id"], job["firmware"]["id"]
    build_dir = ROOT / f"build-release-{firmware}-{board}"
    subprocess.run(["rm", "-rf", str(build_dir)], check=True)
    defaults = ["sdkconfig.defaults"] + [str(f.relative_to(ROOT)) for f in fragments(job)]
    subprocess.run(["idf.py", "-B", str(build_dir), "-D", "IDF_TARGET=esp32c5",
                    "-D", f"SDKCONFIG={build_dir}/sdkconfig",
                    "-D", f"SDKCONFIG_DEFAULTS={';'.join(defaults)}", "build"],
                   cwd=ROOT, check=True)
    check_sdkconfig(build_dir / "sdkconfig", fragments(job))
    target = out / job["file"]
    subprocess.run(["esptool", "--chip", "esp32c5", "merge-bin", "--format", "raw",
                    "-o", str(target), "@flash_args"], cwd=build_dir, check=True)
    if not target.is_file() or target.stat().st_size == 0:
        raise SystemExit(f"{target} was not generated")


def manifest(catalog, jobs, out):
    images = []
    for job in jobs:
        data = (out / job["file"]).read_bytes()
        images.append({
            "firmware": job["firmware"]["id"], "name": job["firmware"]["name"],
            "description": job["firmware"]["description"], "board": job["board"]["id"],
            "chip": "esp32c5", "file": job["file"], "size": len(data),
            "sha256": hashlib.sha256(data).hexdigest(),
        })
    used = {image["board"] for image in images}
    return {"schema": SCHEMA, "boards": [b for b in catalog["boards"] if b["id"] in used],
            "images": images}


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--version", required=True)
    parser.add_argument("--out", required=True, type=Path)
    args = parser.parse_args()
    catalog = json.loads((ROOT / "images.json").read_text())
    jobs = plan(catalog, args.version)
    args.out.mkdir(parents=True, exist_ok=True)
    out = args.out.resolve()
    for job in jobs:
        print(f"Building {job['file']}", flush=True)
        build(job, out)
    (out / MANIFEST_NAME).write_text(json.dumps(manifest(catalog, jobs, out), indent=2) + "\n")
    print(f"Wrote {len(jobs)} images and {MANIFEST_NAME} to {out}")


if __name__ == "__main__":
    sys.exit(main())
