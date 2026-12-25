#!/usr/bin/env python3
"""Evaluate SimRunner trace.csv against either:
  - ground-truth scene geometry & synthetic depth cache (.npz + scene.json), OR
  - real phone recordings from DEV -> REC (CONTRACT.md section 4, no scene.json required).

Computes the 5 metrics from tools/sim/CONTRACT.md section 6:
  1. inside_pct        - % frames inside solid obstacles (None when no scene.json; wall_inside_pct still computed from planes.json)
  2. false_avoid_pct   - % frames AVOID with no persistent obstacle in the 7-probe body band
  3. foot_gap_mm_mean / floor_clip_pct - mean foot clearance (mm) and % floor clipping vs floorY
  4. jerk_count        - number of velocity jumps |dv| > 0.65 m/s between consecutive frames
  5. occ_ok_pct / occ_bad_pct - correct vs incorrect occlusion (vs GT depth or 3x3x3 robust real depth)
"""

from __future__ import annotations

import argparse
import csv
import json
import math
from pathlib import Path
from typing import Any

import numpy as np

SPIDER_GROUND_OFFSET_Y = 0.0645  # footY=-0.098 * BODY_SCALE(0.658)
JERK_DV_THRESHOLD = 0.65
BODY_INSIDE_RADIUS = 0.06
FLOOR_CLIP_MM = -2.0

# Exact 7-point probe band from ArRoomObstacles.java
PROBE_DX = (0.0, -0.045, 0.045, -0.080, 0.080, -0.035, 0.035)
PROBE_DY = (0.02, 0.02, 0.02, 0.03, 0.03, 0.07, 0.07)


def load_recording_feed(feed_dir: Path) -> tuple[dict[str, np.ndarray], dict[str, Any]]:
    """Load a CONTRACT.md section 4 recording folder (manifest.json, poses.csv, depth.bin, optional planes.json)."""
    manifest = json.loads((feed_dir / "manifest.json").read_text(encoding="utf-8"))
    depth_w = int(manifest["depthW"])
    depth_h = int(manifest["depthH"])
    n_expected = int(manifest["frames"])

    raw_depth = np.fromfile(feed_dir / "depth.bin", dtype="<u2")
    pixels_per_frame = depth_w * depth_h
    if pixels_per_frame <= 0:
        raise ValueError(f"Invalid depth dimensions in {feed_dir / 'manifest.json'}: {depth_w}x{depth_h}")
    avail_frames = int(raw_depth.size // pixels_per_frame)
    n_depth = min(n_expected, avail_frames)
    depth_mm = raw_depth[: n_depth * pixels_per_frame].reshape((n_depth, depth_h, depth_w))

    timestamps: list[float] = []
    cam_pos: list[list[float]] = []
    cam_fwd: list[list[float]] = []
    view_mats: list[list[float]] = []
    proj_mats: list[list[float]] = []
    uv_corners: list[list[float]] = []
    color_corr: list[list[float]] = []

    with (feed_dir / "poses.csv").open("r", encoding="utf-8") as fh:
        reader = csv.reader(fh)
        header = next(reader, None)
        if header is None:
            raise ValueError(f"Empty poses.csv in {feed_dir}")
        for cols in reader:
            if not cols or len(cols) < 52:
                continue
            if len(timestamps) >= n_depth:
                break
            timestamps.append(float(cols[1]))
            cam_pos.append([float(v) for v in cols[2:5]])
            cam_fwd.append([float(v) for v in cols[5:8]])
            view_mats.append([float(v) for v in cols[8:24]])
            proj_mats.append([float(v) for v in cols[24:40]])
            uv_corners.append([float(v) for v in cols[40:48]])
            color_corr.append([float(v) for v in cols[48:52]])

    n = len(timestamps)
    depth_mm = depth_mm[:n]

    plane_snapshots: list[dict[str, Any]] = []
    first_floor_y: float | None = None
    planes_path = feed_dir / "planes.json"
    if planes_path.is_file():
        raw_planes = json.loads(planes_path.read_text(encoding="utf-8"))
        if isinstance(raw_planes, list):
            buckets: dict[int, dict[str, Any]] = {}
            for obj in raw_planes:
                if not isinstance(obj, dict):
                    continue
                ts_s = float(obj.get("ts_s", 0.0))
                key = int(round(ts_s * 100.0))
                snap = buckets.setdefault(key, {"ts_s": ts_s, "floorY": None, "walls": [], "tables": []})
                ptype = obj.get("type", "")
                center = obj.get("center")
                if not center or len(center) < 3:
                    continue
                if ptype == "FLOOR":
                    snap["floorY"] = float(center[1])
                    if first_floor_y is None:
                        first_floor_y = float(center[1])
                elif ptype == "WALL":
                    axes = obj.get("axes")
                    if axes and len(axes) >= 9:
                        snap["walls"].append({
                            "center": [float(v) for v in center[:3]],
                            "axes": [float(v) for v in axes[:9]],
                            "halfX": float(obj.get("halfX", 0.5)),
                            "halfZ": float(obj.get("halfZ", 0.5)),
                        })
                elif ptype == "TABLE":
                    snap["tables"].append({
                        "center": [float(v) for v in center[:3]],
                        "halfX": float(obj.get("halfX", 0.5)),
                        "halfZ": float(obj.get("halfZ", 0.5)),
                    })
            plane_snapshots = [buckets[k] for k in sorted(buckets.keys())]

    floor_y = manifest.get("floorY")
    if floor_y is None:
        floor_y = first_floor_y if first_floor_y is not None else -1.0
    else:
        floor_y = float(floor_y)

    cache = {
        "depth_mm": depth_mm,
        "view_mat": np.asarray(view_mats, dtype=np.float32),
        "proj_mat": np.asarray(proj_mats, dtype=np.float32),
        "cam_pos": np.asarray(cam_pos, dtype=np.float32),
        "cam_fwd": np.asarray(cam_fwd, dtype=np.float32),
        "uv_corners": np.asarray(uv_corners, dtype=np.float32),
        "color_correction": np.asarray(color_corr, dtype=np.float32),
        "timestamps_s": np.asarray(timestamps, dtype=np.float32),
    }
    meta = {
        "zone": str(manifest.get("zone", feed_dir.name)),
        "fps": float(manifest.get("fps", 12)),
        "frames": n,
        "depthW": depth_w,
        "depthH": depth_h,
        "floorY": floor_y,
        "plane_snapshots": plane_snapshots,
        "has_frames_jpg": (feed_dir / "frames").is_dir(),
    }
    return cache, meta


def _point_in_solid(
    x: float,
    y: float,
    z: float,
    primitives: list[dict[str, Any]],
    radius: float,
    include_walls: bool,
) -> bool:
    for prim in primitives:
        ptype = prim["type"]
        if ptype == "box":
            cx, cy, cz = prim["center"]
            hx, hy, hz = (v * 0.5 for v in prim["size"])
            if (
                abs(x - cx) <= hx + radius
                and abs(y - cy) <= hy + radius * 0.5
                and abs(z - cz) <= hz + radius
            ):
                return True
        elif ptype == "cyl":
            bx, by, bz = prim["base"]
            rad = float(prim["radius"])
            h = float(prim["height"])
            if by <= y <= by + h + radius * 0.5:
                dx = x - bx
                dz = z - bz
                if dx * dx + dz * dz <= (rad + radius) ** 2:
                    return True
        elif ptype == "plane_v" and include_walls and prim.get("isWall"):
            cx, cy, cz = prim["center"]
            nx, ny, nz = prim["normal"]
            nlen = math.sqrt(nx * nx + ny * ny + nz * nz) or 1.0
            nx, ny, nz = nx / nlen, ny / nlen, nz / nlen
            dist = (x - cx) * nx + (y - cy) * ny + (z - cz) * nz
            if -0.25 <= dist <= radius:
                hw = float(prim["size"][0]) * 0.5
                hh = float(prim["size"][1]) * 0.5
                if abs(nx) > 0.5:
                    if abs(z - cz) <= hw and abs(y - cy) <= hh:
                        return True
                else:
                    if abs(x - cx) <= hw and abs(y - cy) <= hh:
                        return True
    return False


def _point_in_wall_planes(
    x: float,
    y: float,
    z: float,
    walls: list[dict[str, Any]],
    radius: float,
) -> bool:
    for w in walls:
        cx, cy, cz = w["center"]
        ax = w["axes"]
        dx, dy, dz = x - cx, y - cy, z - cz
        # Local Y is the wall plane normal in ARCore
        dist_n = dx * ax[3] + dy * ax[4] + dz * ax[5]
        if -0.25 <= dist_n <= radius:
            lx = abs(dx * ax[0] + dy * ax[1] + dz * ax[2])
            lz = abs(dx * ax[6] + dy * ax[7] + dz * ax[8])
            if lx <= w["halfX"] and lz <= w["halfZ"]:
                return True
    return False


def _ndc_to_pixel(
    width: int,
    height: int,
    uv_corners: np.ndarray,
    ndc_x: float,
    ndc_y: float,
) -> tuple[int, int]:
    sx = ndc_x * 0.5 + 0.5
    sy = ndc_y * 0.5 + 0.5
    c = uv_corners
    bot_u = c[0] + (c[4] - c[0]) * sx
    bot_v = c[1] + (c[5] - c[1]) * sx
    top_u = c[2] + (c[6] - c[2]) * sx
    top_v = c[3] + (c[7] - c[3]) * sx
    u = max(0.0, min(1.0, float(bot_u + (top_u - bot_u) * sy)))
    v = max(0.0, min(1.0, float(bot_v + (top_v - bot_v) * sy)))
    px = min(width - 1, max(0, int(round(u * (width - 1)))))
    py = min(height - 1, max(0, int(round(v * (height - 1)))))
    return px, py


def _sample_depth_ndc(
    depth_frame_mm: np.ndarray,
    uv_corners: np.ndarray,
    ndc_x: float,
    ndc_y: float,
    min_mm: int = 200,
    max_m: float = 8.0,
) -> float:
    h, w = depth_frame_mm.shape
    px, py = _ndc_to_pixel(w, h, uv_corners, ndc_x, ndc_y)
    mm = int(depth_frame_mm[py, px])
    if mm <= min_mm:
        return -1.0
    m = mm * 0.001
    return -1.0 if m > max_m else m


def _sample_depth_robust_ndc(
    depth_mm: np.ndarray,
    idx: int,
    uv_corners: np.ndarray,
    ndc_x: float,
    ndc_y: float,
    min_mm: int = 200,
    max_m: float = 7.5,
) -> float:
    """Spatial 3x3 + temporal 3-frame median of valid real depth samples."""
    n, h, w = depth_mm.shape
    px, py = _ndc_to_pixel(w, h, uv_corners, ndc_x, ndc_y)
    t0 = max(0, idx - 1)
    t1 = min(n, idx + 2)
    y0 = max(0, py - 1)
    y1 = min(h, py + 2)
    x0 = max(0, px - 1)
    x1 = min(w, px + 2)
    patch = depth_mm[t0:t1, y0:y1, x0:x1]
    max_mm = int(round(max_m * 1000.0))
    valid = patch[(patch > min_mm) & (patch <= max_mm)]
    if valid.size < 3:
        return -1.0
    return float(np.median(valid)) * 0.001


def _project_world(
    x: float, y: float, z: float, view_col16: np.ndarray, proj_col16: np.ndarray
) -> tuple[float, float, float, float]:
    """Returns (virtDistM, ndcX, ndcY, clipW)."""
    v = view_col16.reshape(4, 4).T
    p = proj_col16.reshape(4, 4).T
    wp = np.array([x, y, z, 1.0], dtype=np.float64)
    vp = v @ wp
    cp = p @ vp
    virt_d = float(-vp[2])
    cw = float(cp[3])
    if cw <= 0.05:
        return virt_d, 0.0, 0.0, cw
    return virt_d, float(cp[0] / cw), float(cp[1] / cw), cw


def evaluate_trace(
    trace_path: Path,
    scene: dict[str, Any] | None,
    cache: dict[str, np.ndarray],
    entity: str = "spider",
    wall_phase_enabled: bool = True,
    occlusion_margin_mm: int = 450,
    max_depth_m: float = 3.5,
    plane_snapshots: list[dict[str, Any]] | None = None,
    floor_y_override: float | None = None,
) -> dict[str, Any]:
    has_scene = scene is not None
    if has_scene:
        floor_y = float(scene.get("floorY", -1.0)) if floor_y_override is None else float(floor_y_override)
        primitives = scene.get("primitives", [])
    else:
        primitives = []
        if floor_y_override is not None:
            floor_y = float(floor_y_override)
        elif plane_snapshots and plane_snapshots[0].get("floorY") is not None:
            floor_y = float(plane_snapshots[0]["floorY"])
        else:
            floor_y = -1.0

    depth_mm = cache["depth_mm"]
    has_gt_depth = "gt_depth_mm" in cache
    gt_depth_mm = cache["gt_depth_mm"] if has_gt_depth else None
    view_mats = cache["view_mat"]
    proj_mats = cache["proj_mat"]
    uv_corners = cache["uv_corners"]

    with trace_path.open("r", encoding="utf-8") as fh:
        rows = list(csv.DictReader(fh))

    n = len(rows)
    if n == 0:
        return {"frames": 0, "score": 9999.0}

    inside_cnt = 0
    wall_inside_cnt = 0
    avoid_cnt = 0
    wall_state_cnt = 0
    false_avoid_cnt = 0
    floor_clip_cnt = 0
    foot_gaps: list[float] = []
    jerk_cnt = 0
    max_dv = 0.0
    occ_eval_cnt = 0
    occ_ok_cnt = 0
    occ_bad_cnt = 0
    depth_hole_cnt = 0
    depth_probe_cnt = 0

    prev_vx = prev_vy = prev_vz = 0.0
    margin_m = occlusion_margin_mm * 0.001
    snap_idx = 0
    active_walls: list[dict[str, Any]] = []
    if plane_snapshots:
        active_walls = plane_snapshots[0].get("walls", [])
        if not has_scene and floor_y_override is None and plane_snapshots[0].get("floorY") is not None:
            floor_y = float(plane_snapshots[0]["floorY"])

    for i, r in enumerate(rows):
        idx = int(r["idx"])
        if idx >= len(depth_mm):
            break
        ts_s = float(r.get("ts_s", 0.0))
        ex = float(r["entX"])
        ey = float(r["entY"])
        ez = float(r["entZ"])
        vx = float(r["vx"])
        vy = float(r["vy"])
        vz = float(r["vz"])
        obs_state = r["obstacleState"].strip()

        if plane_snapshots:
            while snap_idx + 1 < len(plane_snapshots) and float(plane_snapshots[snap_idx + 1]["ts_s"]) <= ts_s + 1e-4:
                snap_idx += 1
            active_walls = plane_snapshots[snap_idx].get("walls", [])
            if not has_scene and plane_snapshots[snap_idx].get("floorY") is not None:
                floor_y = float(plane_snapshots[snap_idx]["floorY"])

        # 1. Inside solid primitive (synthetic) / inside detected WALL plane (both modes)
        if has_scene:
            if _point_in_solid(ex, ey, ez, primitives, BODY_INSIDE_RADIUS, include_walls=not wall_phase_enabled):
                inside_cnt += 1
            if _point_in_solid(ex, ey, ez, primitives, BODY_INSIDE_RADIUS, include_walls=True) and not _point_in_solid(
                ex, ey, ez, primitives, BODY_INSIDE_RADIUS, include_walls=False
            ):
                wall_inside_cnt += 1
        elif active_walls:
            if _point_in_wall_planes(ex, ey, ez, active_walls, BODY_INSIDE_RADIUS):
                wall_inside_cnt += 1

        virt_d, ndc_x, ndc_y, clip_w = _project_world(ex, ey, ez, view_mats[idx], proj_mats[idx])

        # 2. Obstacle state & false AVOID check
        if obs_state == "WALL":
            wall_state_cnt += 1
        if obs_state == "AVOID":
            avoid_cnt += 1
            if clip_w > 0.05 and abs(ndc_x) <= 0.90 and abs(ndc_y) <= 0.90:
                if has_gt_depth and gt_depth_mm is not None:
                    real_blocker = False
                    for pdx, pdy in zip(PROBE_DX, PROBE_DY):
                        gd = _sample_depth_ndc(gt_depth_mm[idx], uv_corners[idx], ndc_x + pdx, ndc_y + pdy, min_mm=50, max_m=10.0)
                        if 0.20 < gd < virt_d - 0.10:
                            real_blocker = True
                            break
                    if not real_blocker:
                        false_avoid_cnt += 1
                else:
                    # Real recording: blocker is "persistent" if confirmed by >= 2 probes in 3x3x3 robust depth
                    # (or 1 strong persistent probe much closer than entity)
                    confirm_hits = 0
                    strong_hit = False
                    for pdx, pdy in zip(PROBE_DX, PROBE_DY):
                        rd = _sample_depth_robust_ndc(depth_mm, idx, uv_corners[idx], ndc_x + pdx, ndc_y + pdy, min_mm=200, max_m=7.5)
                        if 0.25 < rd < virt_d - 0.12:
                            confirm_hits += 1
                            if rd < virt_d - 0.24:
                                strong_hit = True
                    if confirm_hits < 2 and not strong_hit:
                        false_avoid_cnt += 1

        # 3. Foot gap & floor clipping
        if entity == "spider":
            gap_mm = (ey - SPIDER_GROUND_OFFSET_Y - floor_y) * 1000.0
            foot_gaps.append(gap_mm)
            if gap_mm < FLOOR_CLIP_MM:
                floor_clip_cnt += 1
        else:
            if (ey - 0.12) < floor_y:
                floor_clip_cnt += 1

        # 4. Velocity jerk (skip idx 0..1 startup delta)
        if i >= 2:
            dv = math.sqrt((vx - prev_vx) ** 2 + (vy - prev_vy) ** 2 + (vz - prev_vz) ** 2)
            if dv > max_dv:
                max_dv = dv
            if dv > JERK_DV_THRESHOLD:
                jerk_cnt += 1
        prev_vx, prev_vy, prev_vz = vx, vy, vz

        # 5. Occlusion accuracy
        if clip_w > 0.05 and abs(ndc_x) <= 1.0 and abs(ndc_y) <= 1.0 and 0.25 <= virt_d <= 8.0:
            real_d = _sample_depth_ndc(depth_mm[idx], uv_corners[idx], ndc_x, ndc_y, min_mm=200, max_m=max_depth_m)
            depth_probe_cnt += 1
            if real_d < 0.0:
                depth_hole_cnt += 1
            pred_occ = (real_d > 0.20) and (real_d < virt_d - margin_m)

            if has_gt_depth and gt_depth_mm is not None:
                ref_d = _sample_depth_ndc(gt_depth_mm[idx], uv_corners[idx], ndc_x, ndc_y, min_mm=50, max_m=12.0)
                ref_occ = (ref_d > 0.05) and (ref_d < virt_d - 0.03)
            else:
                ref_d = _sample_depth_robust_ndc(depth_mm, idx, uv_corners[idx], ndc_x, ndc_y, min_mm=200, max_m=7.5)
                ref_occ = (ref_d > 0.20) and (ref_d < virt_d - 0.08)

            occ_eval_cnt += 1
            if pred_occ == ref_occ:
                occ_ok_cnt += 1
            else:
                occ_bad_cnt += 1

    inside_pct: float | None = round(100.0 * inside_cnt / n, 2) if has_scene else None
    wall_inside_pct = 100.0 * wall_inside_cnt / n
    avoid_pct = 100.0 * avoid_cnt / n
    false_avoid_pct = 100.0 * false_avoid_cnt / n
    floor_clip_pct = 100.0 * floor_clip_cnt / n
    foot_gap_mm_mean = float(np.mean(foot_gaps)) if foot_gaps else None
    occ_ok_pct = 100.0 * occ_ok_cnt / occ_eval_cnt if occ_eval_cnt > 0 else 100.0
    occ_bad_pct = 100.0 * occ_bad_cnt / occ_eval_cnt if occ_eval_cnt > 0 else 0.0
    depth_hole_pct = 100.0 * depth_hole_cnt / depth_probe_cnt if depth_probe_cnt > 0 else 0.0

    # Composite cost (lower is better)
    if has_scene and inside_pct is not None:
        score = (
            4.0 * inside_pct
            + 2.5 * false_avoid_pct
            + 3.0 * floor_clip_pct
            + 0.4 * jerk_cnt
            + 1.5 * occ_bad_pct
        )
    else:
        wall_pen = 0.0 if wall_phase_enabled else (4.0 * wall_inside_pct)
        score = (
            wall_pen
            + 2.5 * false_avoid_pct
            + 3.0 * floor_clip_pct
            + 0.4 * jerk_cnt
            + 1.5 * occ_bad_pct
        )

    return {
        "has_scene": has_scene,
        "ref_mode": "gt" if has_gt_depth else "real_smooth",
        "frames": n,
        "inside_pct": inside_pct,
        "wall_inside_pct": round(wall_inside_pct, 2),
        "avoid_pct": round(avoid_pct, 2),
        "wall_state_pct": round(100.0 * wall_state_cnt / n, 2),
        "false_avoid_pct": round(false_avoid_pct, 2),
        "foot_gap_mm_mean": round(foot_gap_mm_mean, 2) if foot_gap_mm_mean is not None else None,
        "floor_clip_pct": round(floor_clip_pct, 2),
        "jerk_count": jerk_cnt,
        "max_dv": round(max_dv, 3),
        "occ_eval_frames": occ_eval_cnt,
        "occ_ok_pct": round(occ_ok_pct, 2),
        "occ_bad_pct": round(occ_bad_pct, 2),
        "depth_hole_pct": round(depth_hole_pct, 2),
        "score": round(score, 3),
    }


def main() -> None:
    ap = argparse.ArgumentParser(description="Compute metrics.json for one SimRunner trace.")
    ap.add_argument("--trace", required=True, type=Path)
    ap.add_argument("--scene", type=Path, help="Optional scene JSON (required only for synthetic ground-truth inside_pct).")
    ap.add_argument("--cache", type=Path, help="Synthetic .npz cache (mutually exclusive with --feed).")
    ap.add_argument("--feed", type=Path, help="Real recording directory (manifest.json, poses.csv, depth.bin, planes.json).")
    ap.add_argument("--entity", default="spider")
    ap.add_argument("--wall-phase", default="true")
    ap.add_argument("--margin-mm", default=450, type=int)
    ap.add_argument("--max-depth", default=3.5, type=float)
    ap.add_argument("--out", type=Path)
    args = ap.parse_args()

    if (args.cache is None) == (args.feed is None):
        raise SystemExit("Pass exactly one of --cache (synthetic .npz) or --feed (real rec_* folder).")

    scene = json.loads(args.scene.read_text(encoding="utf-8")) if args.scene else None
    plane_snapshots = None
    floor_y_override = None

    if args.feed:
        cache, meta = load_recording_feed(args.feed)
        plane_snapshots = meta["plane_snapshots"]
        floor_y_override = meta["floorY"]
    else:
        with np.load(args.cache) as data:
            cache = {k: data[k] for k in data.files}

    res = evaluate_trace(
        args.trace,
        scene,
        cache,
        entity=args.entity,
        wall_phase_enabled=args.wall_phase.lower() == "true",
        occlusion_margin_mm=args.margin_mm,
        max_depth_m=args.max_depth,
        plane_snapshots=plane_snapshots,
        floor_y_override=floor_y_override,
    )
    txt = json.dumps(res, indent=2)
    if args.out:
        args.out.parent.mkdir(parents=True, exist_ok=True)
        args.out.write_text(txt, encoding="utf-8")
    print(txt)


if __name__ == "__main__":
    main()
