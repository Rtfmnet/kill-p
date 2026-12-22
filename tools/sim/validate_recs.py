#!/usr/bin/env python3
"""Validate real ARCore recordings (CONTRACT.md section 4) for tools/sim sweeps.

Scans every subdirectory of --dir (default: ai-sandbox/sim-in) that looks like a
recording folder and assigns a clear verdict:
  - OK   : clean and ready for SimRunner / sweep.py / render.py
  - WARN : usable, with minor caveats (short clip, high holes, no walls, tracking jump, etc.)
  - DROP : unsuitable / corrupted — safe to delete after review

Also writes an optional JSON report (--out) and prints a concise summary table.
"""

from __future__ import annotations

import argparse
import csv
import json
import math
from pathlib import Path
from typing import Any

import numpy as np
from PIL import Image


def _check_single_recording(rec_dir: Path) -> dict[str, Any]:
    reasons: list[str] = []
    warnings: list[str] = []
    info: dict[str, Any] = {
        "folder": rec_dir.name,
        "verdict": "OK",
        "zone": "",
        "frames_manifest": 0,
        "frames_poses": 0,
        "frames_depth": 0,
        "frames_jpg": 0,
        "depth_res": "",
        "duration_s": 0.0,
        "eff_fps": 0.0,
        "hole_pct": 0.0,
        "depth_med_m": 0.0,
        "path_m": 0.0,
        "yaw_span_deg": 0.0,
        "pitch_span_deg": 0.0,
        "max_jump_m": 0.0,
        "plane_snaps": 0,
        "floor_snaps": 0,
        "table_snaps": 0,
        "wall_max": 0,
        "jpg_bad": 0,
        "jpg_res": "",
        "size_mb": 0.0,
        "reasons": reasons,
        "warnings": warnings,
    }

    # Folder disk size
    total_bytes = sum(p.stat().st_size for p in rec_dir.rglob("*") if p.is_file())
    info["size_mb"] = round(total_bytes / (1024.0 * 1024.0), 1)

    manifest_path = rec_dir / "manifest.json"
    poses_path = rec_dir / "poses.csv"
    depth_path = rec_dir / "depth.bin"
    planes_path = rec_dir / "planes.json"
    frames_dir = rec_dir / "frames"

    for req_name, req_path in (
        ("manifest.json", manifest_path),
        ("poses.csv", poses_path),
        ("depth.bin", depth_path),
        ("planes.json", planes_path),
    ):
        if not req_path.is_file():
            reasons.append(f"missing {req_name}")
    if not frames_dir.is_dir():
        warnings.append("missing frames/")

    if reasons:
        info["verdict"] = "DROP"
        return info

    # 1. manifest.json
    try:
        manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
        info["zone"] = str(manifest.get("zone", ""))
        dw = int(manifest["depthW"])
        dh = int(manifest["depthH"])
        n_man = int(manifest["frames"])
        info["frames_manifest"] = n_man
        info["depth_res"] = f"{dw}x{dh}"
    except Exception as exc:
        reasons.append(f"bad manifest.json: {exc}")
        info["verdict"] = "DROP"
        return info

    if dw <= 0 or dh <= 0:
        reasons.append(f"invalid depthW/depthH ({dw}x{dh})")
    if n_man <= 0:
        reasons.append(f"manifest frames={n_man}")

    # 2. depth.bin
    if dw > 0 and dh > 0:
        px_per_frame = dw * dh
        bytes_per_frame = px_per_frame * 2
        depth_bytes = depth_path.stat().st_size
        n_depth = depth_bytes // bytes_per_frame
        info["frames_depth"] = int(n_depth)
        rem = depth_bytes % bytes_per_frame
        if rem != 0:
            warnings.append(f"depth.bin trailing bytes={rem}")
        if n_depth == 0:
            reasons.append("depth.bin empty")
        elif n_man > 0 and abs(n_depth - n_man) > 0:
            warnings.append(f"depth frames={n_depth} != manifest={n_man}")

        if n_depth > 0:
            # Sample up to 60 evenly spaced frames for fast stats (read full file? mmap is instant!)
            mm = np.memmap(depth_path, dtype="<u2", mode="r", shape=(n_depth, dh, dw))
            step = max(1, n_depth // 60)
            sample = np.asarray(mm[::step], dtype=np.uint16)
            hole_pct = 100.0 * float(np.mean(sample == 0))
            valid = sample[(sample > 200) & (sample < 15000)]
            med_m = float(np.median(valid)) * 0.001 if valid.size > 0 else 0.0
            info["hole_pct"] = round(hole_pct, 1)
            info["depth_med_m"] = round(med_m, 2)
            del mm

            if hole_pct > 75.0:
                reasons.append(f"depth holes too high ({hole_pct:.1f}%)")
            elif hole_pct > 45.0:
                warnings.append(f"high depth holes ({hole_pct:.1f}%)")
            if valid.size == 0:
                reasons.append("no valid depth pixels (>0.2m)")

    # 3. poses.csv
    ts_list: list[float] = []
    pos_list: list[tuple[float, float, float]] = []
    yaw_list: list[float] = []
    pitch_list: list[float] = []
    bad_rows = 0
    nan_rows = 0

    try:
        with poses_path.open("r", encoding="utf-8") as fh:
            reader = csv.reader(fh)
            header = next(reader, None)
            if not header or len(header) < 52:
                reasons.append(f"poses.csv header cols={0 if not header else len(header)} (<52)")
            else:
                for cols in reader:
                    if not cols:
                        continue
                    if len(cols) < 52:
                        bad_rows += 1
                        continue
                    vals = [float(v) for v in cols[1:52]]
                    if not all(math.isfinite(v) for v in vals):
                        nan_rows += 1
                        continue
                    ts = vals[0]
                    cx, cy, cz = vals[1], vals[2], vals[3]
                    fx, fy, fz = vals[4], vals[5], vals[6]
                    ts_list.append(ts)
                    pos_list.append((cx, cy, cz))
                    yaw_list.append(math.degrees(math.atan2(fx, -fz)))
                    pitch_list.append(math.degrees(math.asin(max(-1.0, min(1.0, fy)))))
    except Exception as exc:
        reasons.append(f"bad poses.csv: {exc}")

    n_poses = len(ts_list)
    info["frames_poses"] = n_poses
    if bad_rows > 0:
        warnings.append(f"poses bad_rows={bad_rows}")
    if nan_rows > 0:
        reasons.append(f"poses NaN/Inf rows={nan_rows}")
    if n_poses == 0:
        reasons.append("poses.csv has 0 valid rows")
    else:
        if n_man > 0 and n_poses != n_man:
            warnings.append(f"poses frames={n_poses} != manifest={n_man}")
        dur = max(0.0, ts_list[-1] - ts_list[0])
        info["duration_s"] = round(dur, 1)
        info["eff_fps"] = round((n_poses - 1) / dur, 1) if dur > 0.1 else 0.0

        # Non-monotonic timestamps check
        non_mono = sum(1 for i in range(1, n_poses) if ts_list[i] <= ts_list[i - 1])
        if non_mono > 0:
            warnings.append(f"non-monotonic timestamps={non_mono}")

        # Path length & max per-frame jump
        path_m = 0.0
        max_jump = 0.0
        jump_glitches = 0
        for i in range(1, n_poses):
            dx = pos_list[i][0] - pos_list[i - 1][0]
            dy = pos_list[i][1] - pos_list[i - 1][1]
            dz = pos_list[i][2] - pos_list[i - 1][2]
            step_d = math.sqrt(dx * dx + dy * dy + dz * dz)
            path_m += step_d
            if step_d > max_jump:
                max_jump = step_d
            if step_d > 0.45:
                jump_glitches += 1
        info["path_m"] = round(path_m, 2)
        info["max_jump_m"] = round(max_jump, 2)

        # Unwrap yaw to compute total horizontal rotation span
        unwrapped = [yaw_list[0]]
        for i in range(1, n_poses):
            d = yaw_list[i] - yaw_list[i - 1]
            while d > 180.0:
                d -= 360.0
            while d < -180.0:
                d += 360.0
            unwrapped.append(unwrapped[-1] + d)
        yaw_span = max(unwrapped) - min(unwrapped)
        pitch_span = max(pitch_list) - min(pitch_list)
        info["yaw_span_deg"] = round(yaw_span, 1)
        info["pitch_span_deg"] = round(pitch_span, 1)

        if dur < 5.0 or n_poses < 60:
            reasons.append(f"too short ({dur:.1f}s / {n_poses}f)")
        elif dur < 15.0 or n_poses < 160:
            warnings.append(f"short ({dur:.1f}s / {n_poses}f)")

        if path_m < 0.08 and yaw_span < 12.0:
            reasons.append(f"static camera (path={path_m:.2f}m, yaw={yaw_span:.0f}deg)")
        elif yaw_span < 25.0 and path_m < 0.4:
            warnings.append(f"low motion (path={path_m:.2f}m, yaw={yaw_span:.0f}deg)")

        if jump_glitches > 0:
            warnings.append(f"pose jumps >0.45m: {jump_glitches} (max {max_jump:.2f}m)")

    # 4. planes.json
    try:
        planes = json.loads(planes_path.read_text(encoding="utf-8"))
        if not isinstance(planes, list):
            warnings.append("planes.json not a list")
        else:
            snaps: dict[int, dict[str, int]] = {}
            for obj in planes:
                if not isinstance(obj, dict):
                    continue
                k = int(round(float(obj.get("ts_s", 0.0)) * 100.0))
                b = snaps.setdefault(k, {"FLOOR": 0, "TABLE": 0, "WALL": 0})
                t = str(obj.get("type", ""))
                if t in b:
                    b[t] += 1
            info["plane_snaps"] = len(snaps)
            info["floor_snaps"] = sum(1 for b in snaps.values() if b["FLOOR"] > 0)
            info["table_snaps"] = sum(1 for b in snaps.values() if b["TABLE"] > 0)
            info["wall_max"] = max((b["WALL"] for b in snaps.values()), default=0)
            if info["floor_snaps"] == 0:
                warnings.append("no FLOOR plane detected")
            if info["wall_max"] == 0:
                warnings.append("no WALL plane detected")
    except Exception as exc:
        warnings.append(f"bad planes.json: {exc}")

    # 5. frames/*.jpg
    if frames_dir.is_dir():
        jpgs = sorted(frames_dir.glob("*.jpg"))
        info["frames_jpg"] = len(jpgs)
        bad_jpg = 0
        sample_res = ""
        if jpgs:
            # Check all 0-byte files + decode 5 evenly spaced JPEGs
            for jp in jpgs:
                if jp.stat().st_size == 0:
                    bad_jpg += 1
            indices = sorted({0, len(jpgs) // 4, len(jpgs) // 2, (3 * len(jpgs)) // 4, len(jpgs) - 1})
            for idx in indices:
                try:
                    with Image.open(jpgs[idx]) as im:
                        im.verify()
                    with Image.open(jpgs[idx]) as im:
                        sample_res = f"{im.width}x{im.height}"
                except Exception:
                    bad_jpg += 1
        info["jpg_bad"] = bad_jpg
        info["jpg_res"] = sample_res
        if n_man > 0 and len(jpgs) < int(n_man * 0.5):
            reasons.append(f"missing JPEGs ({len(jpgs)}/{n_man})")
        elif n_man > 0 and len(jpgs) != n_man:
            warnings.append(f"jpg frames={len(jpgs)} != manifest={n_man}")
        if bad_jpg > 0:
            warnings.append(f"corrupt/empty JPEGs detected={bad_jpg}")

    # Final verdict
    if reasons:
        info["verdict"] = "DROP"
    elif warnings:
        info["verdict"] = "WARN"
    else:
        info["verdict"] = "OK"
    return info


def main() -> None:
    ap = argparse.ArgumentParser(description="Validate ARCore recordings inside ai-sandbox/sim-in.")
    ap.add_argument("--dir", default=Path("ai-sandbox/sim-in"), type=Path)
    ap.add_argument("--out", type=Path, help="Optional JSON report path.")
    args = ap.parse_args()

    if not args.dir.is_dir():
        raise SystemExit(f"Directory not found: {args.dir}")

    rec_dirs = sorted(
        d for d in args.dir.iterdir()
        if d.is_dir() and any((d / f).exists() for f in ("manifest.json", "poses.csv", "depth.bin"))
    )
    if not rec_dirs:
        raise SystemExit(f"No recording directories found in {args.dir}")

    results = [_check_single_recording(d) for d in rec_dirs]

    print(
        f"{'Verdict':<7} | {'Folder':<38} | {'Dur(s)':>6} | {'FPS':>4} | {'Frames':>6} | "
        f"{'Depth':>7} | {'Holes%':>6} | {'Med(m)':>6} | {'Path(m)':>7} | {'Yaw':>5} | {'W/T/F':<7} | {'MB':>5}"
    )
    print("-" * 138)
    for r in results:
        wtf = f"{r['wall_max']}/{r['table_snaps']}/{r['floor_snaps']}"
        print(
            f"{r['verdict']:<7} | {r['folder']:<38} | {r['duration_s']:>6.1f} | {r['eff_fps']:>4.1f} | "
            f"{r['frames_manifest']:>6} | {r['depth_res']:>7} | {r['hole_pct']:>6.1f} | {r['depth_med_m']:>6.2f} | "
            f"{r['path_m']:>7.2f} | {r['yaw_span_deg']:>5.0f} | {wtf:<7} | {r['size_mb']:>5.1f}"
        )
        for msg in r["reasons"]:
            print(f"    [DROP] {msg}")
        for msg in r["warnings"]:
            print(f"    [WARN] {msg}")

    counts = {v: sum(1 for r in results if r["verdict"] == v) for v in ("OK", "WARN", "DROP")}
    total_mb = sum(r["size_mb"] for r in results)
    print("-" * 138)
    print(f"Summary: total={len(results)} | OK={counts['OK']} | WARN={counts['WARN']} | DROP={counts['DROP']} | size={total_mb:.1f} MB")

    if args.out:
        args.out.parent.mkdir(parents=True, exist_ok=True)
        args.out.write_text(json.dumps(results, indent=2, ensure_ascii=False), encoding="utf-8")


if __name__ == "__main__":
    main()
