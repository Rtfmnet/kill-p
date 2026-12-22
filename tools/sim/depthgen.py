#!/usr/bin/env python3
"""Synthetic ARCore-style depth generator and feed exporter for tools/sim.

Reads a scene JSON (CONTRACT.md section 2) and camera path JSON, raytraces
clean optical-Z depth at 160x120, applies a seeded ARCore noise model (noise ~ d^2,
edge holes, thin-object dropout, temporal flicker), and writes:
  - <cache_dir>/<key>.npz  (CONTRACT.md section 3 + optional gt_depth_mm)
  - <cache_dir>/<key>/{manifest.json, poses.csv, depth.bin, planes.json} (section 4)
"""

from __future__ import annotations

import argparse
import csv
import json
import math
import time
from pathlib import Path
from typing import Any

import numpy as np


DEFAULT_UV_CORNERS = np.array([0.0, 1.0, 0.0, 0.0, 1.0, 1.0, 1.0, 0.0], dtype=np.float32)
DEFAULT_COLOR_CORR = np.array([1.0, 1.0, 1.0, 1.0], dtype=np.float32)
INF_DEPTH = 1e6


def smoothstep(u: float) -> float:
    u = max(0.0, min(1.0, u))
    return u * u * (3.0 - 2.0 * u)


def normalize(v: np.ndarray) -> np.ndarray:
    n = float(np.linalg.norm(v))
    return v / n if n > 1e-8 else v


def plane_basis(normal: list[float] | np.ndarray) -> tuple[np.ndarray, np.ndarray, np.ndarray]:
    """ARCore plane basis: local +Y = normal, X and Z span the plane (right-handed)."""
    axis_y = normalize(np.asarray(normal, dtype=np.float64))
    ref = np.array([0.0, 1.0, 0.0], dtype=np.float64)
    if abs(float(np.dot(ref, axis_y))) > 0.99:
        ref = np.array([1.0, 0.0, 0.0], dtype=np.float64)
    axis_x = normalize(np.cross(ref, axis_y))
    axis_z = normalize(np.cross(axis_x, axis_y))
    return axis_x, axis_y, axis_z


def build_view_mat_col_major(pos: np.ndarray, fwd: np.ndarray) -> tuple[np.ndarray, np.ndarray, np.ndarray]:
    """Matches android.opengl.Matrix.setLookAtM; returns (view_col16, right, up)."""
    f = normalize(fwd)
    world_up = np.array([0.0, 1.0, 0.0], dtype=np.float64)
    r = normalize(np.cross(f, world_up))
    u = np.cross(r, f)
    m = np.eye(4, dtype=np.float64)
    m[0, :3] = r
    m[1, :3] = u
    m[2, :3] = -f
    m[0, 3] = -float(np.dot(r, pos))
    m[1, 3] = -float(np.dot(u, pos))
    m[2, 3] = float(np.dot(f, pos))
    return m.T.reshape(16).astype(np.float32), r, u


def build_proj_mat_col_major(fov_deg: float, aspect: float, near: float = 0.1, far: float = 20.0) -> np.ndarray:
    """Matches android.opengl.Matrix.perspectiveM (column-major)."""
    f = 1.0 / math.tan(math.radians(fov_deg) * 0.5)
    m = np.zeros(16, dtype=np.float32)
    m[0] = f / aspect
    m[5] = f
    m[10] = (far + near) / (near - far)
    m[11] = -1.0
    m[14] = (2.0 * far * near) / (near - far)
    return m


def interpolate_keyframes(path_cfg: dict[str, Any]) -> tuple[np.ndarray, np.ndarray, np.ndarray, np.ndarray]:
    fps = float(path_cfg.get("fps", 15))
    duration = float(path_cfg["duration_s"])
    n = int(round(duration * fps))
    timestamps = np.arange(n, dtype=np.float32) / fps
    kfs = sorted(path_cfg["keyframes"], key=lambda k: float(k["t"]))
    shake_pos = float(path_cfg.get("shake_pos_m", 0.0))
    shake_rot = float(path_cfg.get("shake_rot_deg", 0.0))

    cam_pos = np.zeros((n, 3), dtype=np.float64)
    cam_fwd = np.zeros((n, 3), dtype=np.float64)

    for i, t in enumerate(timestamps):
        tf = float(t)
        if tf <= float(kfs[0]["t"]):
            k0 = k1 = kfs[0]
            alpha = 0.0
        elif tf >= float(kfs[-1]["t"]):
            k0 = k1 = kfs[-1]
            alpha = 0.0
        else:
            k0 = kfs[0]
            k1 = kfs[-1]
            alpha = 0.0
            for j in range(len(kfs) - 1):
                t0 = float(kfs[j]["t"])
                t1 = float(kfs[j + 1]["t"])
                if t0 <= tf <= t1:
                    k0, k1 = kfs[j], kfs[j + 1]
                    alpha = smoothstep((tf - t0) / max(1e-6, t1 - t0))
                    break

        p0 = np.asarray(k0["pos"], dtype=np.float64)
        p1 = np.asarray(k1["pos"], dtype=np.float64)
        pos = p0 + (p1 - p0) * alpha
        yaw = float(k0["yaw_deg"]) + (float(k1["yaw_deg"]) - float(k0["yaw_deg"])) * alpha
        pitch = float(k0["pitch_deg"]) + (float(k1["pitch_deg"]) - float(k0["pitch_deg"])) * alpha

        if shake_pos > 0.0:
            pos[0] += shake_pos * math.sin(tf * 3.7)
            pos[1] += shake_pos * 0.7 * math.sin(tf * 5.3 + 0.8)
            pos[2] += shake_pos * 0.5 * math.cos(tf * 2.9 + 1.4)
        if shake_rot > 0.0:
            yaw += shake_rot * math.sin(tf * 4.1 + 0.3)
            pitch += shake_rot * 0.8 * math.cos(tf * 4.9 + 1.1)

        yr = math.radians(yaw)
        pr = math.radians(pitch)
        fwd = np.array([
            -math.sin(yr) * math.cos(pr),
            math.sin(pr),
            -math.cos(yr) * math.cos(pr),
        ], dtype=np.float64)
        cam_pos[i] = pos
        cam_fwd[i] = normalize(fwd)

    return timestamps, cam_pos, cam_fwd, np.zeros(0)


def raytrace_frame(
    origin: np.ndarray,
    dirs: np.ndarray,
    floor_y: float,
    primitives: list[dict[str, Any]],
) -> tuple[np.ndarray, np.ndarray]:
    """Trace unnormalized camera rays (where t == optical Z depth).
    Returns (depth_m [H, W], is_thin [H, W] bool).
    """
    h, w, _ = dirs.shape
    dx = dirs[..., 0]
    dy = dirs[..., 1]
    dz = dirs[..., 2]
    ox, oy, oz = float(origin[0]), float(origin[1]), float(origin[2])

    depth = np.full((h, w), INF_DEPTH, dtype=np.float64)
    is_thin = np.zeros((h, w), dtype=bool)

    # Infinite floor plane y = floor_y
    with np.errstate(divide="ignore", invalid="ignore"):
        t_floor = (floor_y - oy) / dy
    valid = (dy < -1e-6) & (t_floor > 0.05) & (t_floor < depth)
    depth[valid] = t_floor[valid]

    for prim in primitives:
        ptype = prim["type"]
        if ptype == "plane_v":
            center = np.asarray(prim["center"], dtype=np.float64)
            ax_x, ax_y, ax_z = plane_basis(prim["normal"])
            hw = float(prim["size"][0]) * 0.5
            hh = float(prim["size"][1]) * 0.5
            denom = dx * ax_y[0] + dy * ax_y[1] + dz * ax_y[2]
            ocx, ocy, ocz = center[0] - ox, center[1] - oy, center[2] - oz
            num = ocx * ax_y[0] + ocy * ax_y[1] + ocz * ax_y[2]
            with np.errstate(divide="ignore", invalid="ignore"):
                t = num / denom
            cand = (np.abs(denom) > 1e-6) & (t > 0.05) & (t < depth)
            if np.any(cand):
                px = ox + t[cand] * dx[cand] - center[0]
                py = oy + t[cand] * dy[cand] - center[1]
                pz = oz + t[cand] * dz[cand] - center[2]
                lx = np.abs(px * ax_x[0] + py * ax_x[1] + pz * ax_x[2])
                lz = np.abs(px * ax_z[0] + py * ax_z[1] + pz * ax_z[2])
                hit = (lx <= hw) & (lz <= hh)
                if np.any(hit):
                    idx = np.flatnonzero(cand)[hit]
                    depth.ravel()[idx] = t.ravel()[idx]
                    is_thin.ravel()[idx] = False

        elif ptype == "box":
            cx, cy, cz = (float(v) for v in prim["center"])
            hx, hy, hz = (float(v) * 0.5 for v in prim["size"])
            bmin = (cx - hx, cy - hy, cz - hz)
            bmax = (cx + hx, cy + hy, cz + hz)
            tmin = np.full((h, w), -INF_DEPTH, dtype=np.float64)
            tmax = np.full((h, w), INF_DEPTH, dtype=np.float64)
            for orig_c, d_c, mn, mx in ((ox, dx, bmin[0], bmax[0]), (oy, dy, bmin[1], bmax[1]), (oz, dz, bmin[2], bmax[2])):
                with np.errstate(divide="ignore", invalid="ignore"):
                    inv = np.where(np.abs(d_c) > 1e-9, 1.0 / d_c, np.inf)
                    t1 = (mn - orig_c) * inv
                    t2 = (mx - orig_c) * inv
                # Handle rays parallel to slab
                par = np.abs(d_c) <= 1e-9
                if np.any(par):
                    outside = (orig_c < mn) | (orig_c > mx)
                    if outside:
                        t1 = np.where(par, INF_DEPTH, t1)
                        t2 = np.where(par, -INF_DEPTH, t2)
                    else:
                        t1 = np.where(par, -INF_DEPTH, t1)
                        t2 = np.where(par, INF_DEPTH, t2)
                tmin = np.maximum(tmin, np.minimum(t1, t2))
                tmax = np.minimum(tmax, np.maximum(t1, t2))
            hit = (tmax >= np.maximum(tmin, 0.05)) & (tmin > 0.05) & (tmin < depth)
            if np.any(hit):
                depth[hit] = tmin[hit]
                is_thin[hit] = False

        elif ptype == "cyl":
            bx, by, bz = (float(v) for v in prim["base"])
            rad = float(prim["radius"])
            height = float(prim["height"])
            y_top = by + height
            thin_flag = rad <= 0.045

            ocx = ox - bx
            ocz = oz - bz
            a = dx * dx + dz * dz
            b = 2.0 * (ocx * dx + ocz * dz)
            c = ocx * ocx + ocz * ocz - rad * rad
            disc = b * b - 4.0 * a * c
            valid_q = (a > 1e-9) & (disc >= 0.0)
            if np.any(valid_q):
                sqrt_d = np.sqrt(np.maximum(disc, 0.0))
                with np.errstate(divide="ignore", invalid="ignore"):
                    t0 = (-b - sqrt_d) / (2.0 * a)
                    t1 = (-b + sqrt_d) / (2.0 * a)
                for tc in (t0, t1):
                    y_hit = oy + tc * dy
                    hit = valid_q & (tc > 0.05) & (tc < depth) & (y_hit >= by) & (y_hit <= y_top)
                    if np.any(hit):
                        depth[hit] = tc[hit]
                        is_thin[hit] = thin_flag

            # Top cap disk
            with np.errstate(divide="ignore", invalid="ignore"):
                t_cap = (y_top - oy) / dy
            cand = (np.abs(dy) > 1e-6) & (t_cap > 0.05) & (t_cap < depth)
            if np.any(cand):
                rx = ox + t_cap[cand] * dx[cand] - bx
                rz = oz + t_cap[cand] * dz[cand] - bz
                hit_cap = (rx * rx + rz * rz) <= (rad * rad)
                if np.any(hit_cap):
                    idx = np.flatnonzero(cand)[hit_cap]
                    depth.ravel()[idx] = t_cap.ravel()[idx]
                    is_thin.ravel()[idx] = thin_flag

    return depth, is_thin


def apply_arcore_noise(gt_depth: np.ndarray, is_thin: np.ndarray, rng: np.random.Generator) -> np.ndarray:
    """Apply ARCore-like noise: sigma ~ d^2, edge holes, thin-object dropout, flicker."""
    valid = (gt_depth >= 0.20) & (gt_depth <= 8.0)
    noisy = gt_depth.copy()

    # Global per-frame slight bias drift (depth flicker)
    frame_bias = float(rng.normal(0.0, 0.008))
    sigma = 0.004 + 0.009 * (np.minimum(gt_depth, 6.0) ** 2)
    noisy += frame_bias + rng.normal(0.0, 1.0, size=gt_depth.shape) * sigma

    # Edge dropout where neighboring depth jumps sharply
    gx = np.zeros_like(gt_depth)
    gy = np.zeros_like(gt_depth)
    gx[:, 1:-1] = np.abs(gt_depth[:, 2:] - gt_depth[:, :-2])
    gy[1:-1, :] = np.abs(gt_depth[2:, :] - gt_depth[:-2, :])
    is_edge = np.maximum(gx, gy) > 0.14
    edge_drop = is_edge & (rng.random(gt_depth.shape) < 0.30)

    # Thin-object dropout increases with distance (ARCore misses thin chair legs/poles)
    thin_prob = np.clip(0.20 + 0.12 * (gt_depth - 1.0), 0.18, 0.55)
    thin_drop = is_thin & (rng.random(gt_depth.shape) < thin_prob)

    # General sensor speckle dropout (~1.5%)
    rand_drop = rng.random(gt_depth.shape) < 0.015

    keep = valid & (noisy >= 0.20) & (noisy <= 8.0) & (~edge_drop) & (~thin_drop) & (~rand_drop)
    mm = np.zeros(gt_depth.shape, dtype=np.uint16)
    mm[keep] = np.clip(np.round(noisy[keep] * 1000.0), 1, 65535).astype(np.uint16)
    return mm


def generate_cache(
    scene_path: Path,
    path_path: Path,
    cache_root: Path,
    noise_seed: int = 101,
    force: bool = False,
) -> tuple[Path, Path]:
    scene = json.loads(scene_path.read_text(encoding="utf-8"))
    path_cfg = json.loads(path_path.read_text(encoding="utf-8"))

    key = f"{scene['name']}_{path_cfg['name']}_s{noise_seed}"
    npz_path = cache_root / f"{key}.npz"
    feed_dir = cache_root / key

    if (
        not force
        and npz_path.is_file()
        and (feed_dir / "poses.csv").is_file()
        and (feed_dir / "depth.bin").is_file()
        and (feed_dir / "planes.json").is_file()
    ):
        print(f"[depthgen] Cache hit: {npz_path}")
        return npz_path, feed_dir

    t0 = time.perf_counter()
    cache_root.mkdir(parents=True, exist_ok=True)
    feed_dir.mkdir(parents=True, exist_ok=True)

    width = int(path_cfg.get("width", 160))
    height = int(path_cfg.get("height", 120))
    fov_deg = float(path_cfg.get("fov_deg", 62.0))
    aspect = float(path_cfg.get("aspect", 0.75))
    floor_y = float(scene.get("floorY", -1.0))
    primitives = scene.get("primitives", [])

    timestamps, cam_pos, cam_fwd, _ = interpolate_keyframes(path_cfg)
    n = len(timestamps)
    proj_mat = build_proj_mat_col_major(fov_deg, aspect, near=0.1, far=20.0)
    f = 1.0 / math.tan(math.radians(fov_deg) * 0.5)

    # Precompute camera-space ray grid (row 0 = top -> ndcY = +1)
    u = np.linspace(0.0, 1.0, width, dtype=np.float64)
    v = np.linspace(0.0, 1.0, height, dtype=np.float64)
    uu, vv = np.meshgrid(u, v)
    rx = (2.0 * uu - 1.0) * aspect / f
    ry = (1.0 - 2.0 * vv) / f

    depth_mm = np.zeros((n, height, width), dtype=np.uint16)
    gt_depth_mm = np.zeros((n, height, width), dtype=np.uint16)
    view_mats = np.zeros((n, 16), dtype=np.float32)
    proj_mats = np.repeat(proj_mat[None, :], n, axis=0)
    uv_corners = np.repeat(DEFAULT_UV_CORNERS[None, :], n, axis=0)
    color_corr = np.repeat(DEFAULT_COLOR_CORR[None, :], n, axis=0)

    rng = np.random.default_rng(noise_seed)
    for i in range(n):
        vm, right, up = build_view_mat_col_major(cam_pos[i], cam_fwd[i])
        view_mats[i] = vm
        fwd = cam_fwd[i]
        dirs = (
            rx[..., None] * right[None, None, :]
            + ry[..., None] * up[None, None, :]
            + fwd[None, None, :]
        )
        gt_d, is_thin = raytrace_frame(cam_pos[i], dirs, floor_y, primitives)
        gt_valid = (gt_d >= 0.05) & (gt_d <= 20.0)
        gt_frame = np.zeros((height, width), dtype=np.uint16)
        gt_frame[gt_valid] = np.clip(np.round(gt_d[gt_valid] * 1000.0), 1, 65535).astype(np.uint16)
        gt_depth_mm[i] = gt_frame
        depth_mm[i] = apply_arcore_noise(gt_d, is_thin, rng)

    np.savez_compressed(
        npz_path,
        depth_mm=depth_mm,
        gt_depth_mm=gt_depth_mm,
        view_mat=view_mats,
        proj_mat=proj_mats,
        cam_pos=cam_pos.astype(np.float32),
        cam_fwd=cam_fwd.astype(np.float32),
        uv_corners=uv_corners,
        color_correction=color_corr,
        timestamps_s=timestamps,
    )

    # Export CONTRACT.md section 4 feed so SimRunner reads synthetic and real recordings identically
    manifest = {
        "zone": scene["name"],
        "path": path_cfg["name"],
        "noiseSeed": noise_seed,
        "depthW": width,
        "depthH": height,
        "fps": int(round(float(path_cfg.get("fps", 15)))),
        "frames": n,
        "floorY": floor_y,
    }
    (feed_dir / "manifest.json").write_text(json.dumps(manifest, indent=2), encoding="utf-8")

    # Tightly packed little-endian uint16 depth.bin
    depth_mm.astype("<u2", copy=False).tofile(feed_dir / "depth.bin")

    # poses.csv
    header = (
        ["idx", "ts_s", "camX", "camY", "camZ", "fwdX", "fwdY", "fwdZ"]
        + [f"view{j}" for j in range(16)]
        + [f"proj{j}" for j in range(16)]
        + [f"uv{j}" for j in range(8)]
        + [f"cc{j}" for j in range(4)]
    )
    with (feed_dir / "poses.csv").open("w", newline="", encoding="utf-8") as fh:
        wr = csv.writer(fh)
        wr.writerow(header)
        for i in range(n):
            row = [
                i,
                f"{timestamps[i]:.5f}",
                *[f"{v:.5f}" for v in cam_pos[i]],
                *[f"{v:.5f}" for v in cam_fwd[i]],
                *[f"{v:.6f}" for v in view_mats[i]],
                *[f"{v:.6f}" for v in proj_mats[i]],
                *[f"{v:.5f}" for v in uv_corners[i]],
                *[f"{v:.4f}" for v in color_corr[i]],
            ]
            wr.writerow(row)

    # planes.json (walls & table & floor snapshot)
    planes: list[dict[str, Any]] = [
        {
            "ts_s": 0.0,
            "type": "FLOOR",
            "center": [0.0, floor_y, -1.0],
            "axes": [1, 0, 0, 0, 1, 0, 0, 0, 1],
            "halfX": 4.0,
            "halfZ": 4.0,
        }
    ]
    for prim in primitives:
        if prim.get("isWall") and prim["type"] == "plane_v":
            ax_x, ax_y, ax_z = plane_basis(prim["normal"])
            planes.append({
                "ts_s": 0.0,
                "type": "WALL",
                "center": prim["center"],
                "axes": [round(float(x), 6) for x in (*ax_x, *ax_y, *ax_z)],
                "halfX": float(prim["size"][0]) * 0.5,
                "halfZ": float(prim["size"][1]) * 0.5,
            })
        elif prim.get("isTable") and prim["type"] == "box":
            cx, cy, cz = prim["center"]
            sx, sy, sz = prim["size"]
            planes.append({
                "ts_s": 0.0,
                "type": "TABLE",
                "center": [cx, cy + sy * 0.5, cz],
                "axes": [1, 0, 0, 0, 1, 0, 0, 0, 1],
                "halfX": sx * 0.5,
                "halfZ": sz * 0.5,
            })
    (feed_dir / "planes.json").write_text(json.dumps(planes, indent=2), encoding="utf-8")

    dt = time.perf_counter() - t0
    holes_pct = 100.0 * float(np.mean(depth_mm == 0))
    print(f"[depthgen] Generated {n} frames ({width}x{height}) in {dt:.2f}s | holes={holes_pct:.1f}% -> {npz_path}")
    return npz_path, feed_dir


def main() -> None:
    ap = argparse.ArgumentParser(description="Generate synthetic ARCore depth cache (.npz + feed dir).")
    ap.add_argument("--scene", required=True, type=Path)
    ap.add_argument("--path", required=True, type=Path)
    ap.add_argument("--cache-dir", default=Path("ai-sandbox/sim-cache"), type=Path)
    ap.add_argument("--noise-seed", default=101, type=int)
    ap.add_argument("--force", action="store_true")
    args = ap.parse_args()
    generate_cache(args.scene, args.path, args.cache_dir, args.noise_seed, args.force)


if __name__ == "__main__":
    main()
