#!/usr/bin/env python3
"""Parameter sweep over ArTuning using real SimRunner (single-JVM --batch) and metrics.py.

Supports two input modes:
  1. Synthetic: --scene room_test.json --paths room_walk.json,room_pan.json
  2. Real DEV -> REC recordings: --rec rec_kitchen_20261222_120000 (or --rec all)

Outputs inside <out_dir>:
  - results.csv   (all configs sorted by composite score, lower is better)
  - metrics.json  (baseline + top 3 summary)
  - top3.md       (<= 60 lines report matching tools/sim/CONTRACT.md section 6)
"""

from __future__ import annotations

import argparse
import csv
import json
import random
import shutil
import subprocess
import time
from datetime import datetime
from pathlib import Path
from typing import Any

import numpy as np

from depthgen import generate_cache
from metrics import evaluate_trace, load_recording_feed

DEFAULTS: dict[str, Any] = {
    "wallMargin": 0.34,
    "wallFrontMargin": 0.28,
    "wallBackDepth": -1.20,
    "wallRayTolerance": 0.34,
    "depthTriggerDiff": 0.14,
    "thinTriggerDiff": 0.24,
    "minSafeDist": 0.85,
    "obstacleClearance": 0.28,
    "occlusionMarginMm": 350,
    "maxDepthMeters": 3.5,
}

GRID: dict[str, list[Any]] = {
    "depthTriggerDiff": [0.08, 0.14, 0.20, 0.28],
    "thinTriggerDiff": [0.16, 0.24, 0.34],
    "minSafeDist": [0.65, 0.85, 1.05],
    "obstacleClearance": [0.18, 0.28, 0.40],
    "occlusionMarginMm": [150, 250, 350, 450, 550],
    "maxDepthMeters": [2.8, 3.5, 4.5],
    "wallRayTolerance": [0.24, 0.34, 0.48],
}


def build_configs(max_configs: int, sweep_seed: int = 7) -> list[tuple[str, dict[str, Any]]]:
    configs: list[tuple[str, dict[str, Any]]] = [("baseline", dict(DEFAULTS))]
    seen: set[tuple[Any, ...]] = {tuple(DEFAULTS.values())}

    # 1. Single-parameter ablations around baseline (high signal!)
    for key, vals in GRID.items():
        for v in vals:
            if v == DEFAULTS[key]:
                continue
            cfg = dict(DEFAULTS)
            cfg[key] = v
            sig = tuple(cfg.values())
            if sig not in seen:
                seen.add(sig)
                configs.append((f"ab_{key}_{v}", cfg))

    # 2. Deterministic random combinations to explore parameter interactions
    rng = random.Random(sweep_seed)
    idx = 1
    attempts = 0
    while len(configs) < max_configs and attempts < max_configs * 20:
        attempts += 1
        cfg = dict(DEFAULTS)
        for key, vals in GRID.items():
            cfg[key] = rng.choice(vals)
        sig = tuple(cfg.values())
        if sig in seen:
            continue
        seen.add(sig)
        configs.append((f"mix_{idx:02d}", cfg))
        idx += 1

    return configs[:max_configs]


def tuning_to_csv(cfg: dict[str, Any]) -> str:
    return ",".join(f"{k}={cfg[k]}" for k in DEFAULTS)


def resolve_rec_dirs(rec_arg: str, sim_in_dir: Path) -> list[Path]:
    raw = rec_arg.strip()
    if raw.lower() == "all":
        if not sim_in_dir.is_dir():
            raise FileNotFoundError(f"sim-in directory not found: {sim_in_dir}")
        dirs = sorted(
            d for d in sim_in_dir.iterdir()
            if d.is_dir() and (d / "manifest.json").is_file()
        )
        if not dirs:
            raise FileNotFoundError(f"No recordings with manifest.json found in {sim_in_dir}")
        return dirs

    out: list[Path] = []
    for token in raw.split(","):
        t = token.strip()
        if not t:
            continue
        p = Path(t)
        if p.is_dir() and (p / "manifest.json").is_file():
            out.append(p)
        elif (sim_in_dir / t).is_dir() and (sim_in_dir / t / "manifest.json").is_file():
            out.append(sim_in_dir / t)
        else:
            raise FileNotFoundError(f"Recording folder not found (expected manifest.json): {t}")
    if not out:
        raise ValueError("No valid recording directories specified in --rec")
    return out


def aggregate_metrics(items: list[dict[str, Any]]) -> dict[str, Any]:
    keys_mean = [
        "wall_inside_pct",
        "avoid_pct",
        "wall_state_pct",
        "false_avoid_pct",
        "floor_clip_pct",
        "occ_ok_pct",
        "occ_bad_pct",
        "depth_hole_pct",
        "score",
    ]
    out: dict[str, Any] = {}
    for k in keys_mean:
        out[k] = round(sum(float(x.get(k, 0.0)) for x in items) / len(items), 2)
    insides = [float(x["inside_pct"]) for x in items if x.get("inside_pct") is not None]
    out["inside_pct"] = round(sum(insides) / len(insides), 2) if insides else None
    out["jerk_count"] = sum(int(x["jerk_count"]) for x in items)
    out["max_dv"] = round(max(float(x["max_dv"]) for x in items), 3)
    gaps = [float(x["foot_gap_mm_mean"]) for x in items if x.get("foot_gap_mm_mean") is not None]
    out["foot_gap_mm_mean"] = round(sum(gaps) / len(gaps), 2) if gaps else None
    out["frames"] = sum(int(x["frames"]) for x in items)
    return out


def format_top3_md(
    title: str,
    source_mode: str,
    ref_mode: str,
    feed_names: list[str],
    entities: list[str],
    total_configs: int,
    elapsed_s: float,
    baseline: dict[str, Any],
    top3: list[dict[str, Any]],
) -> str:
    score_formula = (
        "`4*inside + 2.5*false_avoid + 3*floor_clip + 0.4*jerks + 1.5*occ_bad`"
        if source_mode == "synthetic"
        else "`2.5*false_avoid + 3*floor_clip + 0.4*jerks + 1.5*occ_bad` (no `scene.json`)"
    )
    lines = [
        f"# Top-3 ArTuning ({title})",
        "",
        f"- Source: `{source_mode}` (`{ref_mode}`) | Feeds: `{', '.join(feed_names)}` | Entities: `{', '.join(entities)}` | Configs: `{total_configs}` | Time: `{elapsed_s:.1f}s`",
        f"- Composite `score` (lower is better): {score_formula}",
        "",
        "## Metrics Summary",
        "",
        "| Rank | Config | score | inside% | falseAvoid% | footGap(mm) | floorClip% | jerks | occOk% | occBad% |",
        "|---:|---|---:|---:|---:|---:|---:|---:|---:|---:|",
    ]

    def row_str(rank: str, r: dict[str, Any]) -> str:
        ins = f"{r['inside_pct']:.2f}" if r.get("inside_pct") is not None else "-"
        fg = f"{r['foot_gap_mm_mean']:.1f}" if r["foot_gap_mm_mean"] is not None else "-"
        return (
            f"| {rank} | `{r['id']}` | {r['score']:.2f} | {ins} | "
            f"{r['false_avoid_pct']:.2f} | {fg} | {r['floor_clip_pct']:.2f} | "
            f"{r['jerk_count']} | {r['occ_ok_pct']:.2f} | {r['occ_bad_pct']:.2f} |"
        )

    lines.append(row_str("Base", baseline))
    for i, r in enumerate(top3, start=1):
        lines.append(row_str(f"P{i}", r))

    lines.extend([
        "",
        "## Tunable Parameters (Baseline vs P1-P3)",
        "",
        "| Param | Base | P1 | P2 | P3 |",
        "|---|---:|---:|---:|---:|",
    ])
    for k in DEFAULTS:
        vals = [str(baseline[k])] + [str(r[k]) for r in top3]
        lines.append(f"| `{k}` | " + " | ".join(vals) + " |")

    lines.extend([
        "",
        "## Deltas vs Baseline",
        "",
    ])
    for i, r in enumerate(top3, start=1):
        ds = r["score"] - baseline["score"]
        d_occ = r["occ_ok_pct"] - baseline["occ_ok_pct"]
        d_fa = r["false_avoid_pct"] - baseline["false_avoid_pct"]
        if r.get("inside_pct") is not None and baseline.get("inside_pct") is not None:
            ins_part = f"inside `{r['inside_pct'] - baseline['inside_pct']:+.2f}%`, "
        else:
            ins_part = f"hole `{r['depth_hole_pct']:.1f}%`, "
        lines.append(
            f"{i}. **P{i} (`{r['id']}`)**: score `{ds:+.2f}`, {ins_part}"
            f"falseAvoid `{d_fa:+.2f}%`, occOk `{d_occ:+.2f}%`, jerks `{r['jerk_count'] - baseline['jerk_count']:+d}`."
        )

    return "\n".join(lines[:58]) + "\n"


def main() -> None:
    ap = argparse.ArgumentParser(description="Run ArTuning sweep via SimRunner --batch + metrics.py.")
    ap.add_argument("--scene", type=Path, help="Scene JSON for synthetic sweeps.")
    ap.add_argument("--paths", help="Comma-separated path JSON paths for synthetic sweeps.")
    ap.add_argument("--rec", help="Real recording(s): folder name(s) in --sim-in, path(s), or 'all'.")
    ap.add_argument("--sim-in", default=Path("ai-sandbox/sim-in"), type=Path)
    ap.add_argument("--entities", default="spider,drone", help="Comma-separated entities")
    ap.add_argument("--mode", default="ai", choices=["ai", "test"])
    ap.add_argument("--difficulty", default="medium", choices=["easy", "medium", "hard"])
    ap.add_argument("--seed", default=42, type=int)
    ap.add_argument("--noise-seed", default=101, type=int)
    ap.add_argument("--max-configs", default=36, type=int)
    ap.add_argument("--classes-dir", default=Path("build/sim/classes"), type=Path)
    ap.add_argument("--java-bin", default=r"C:\Program Files\Android\Android Studio\jbr\bin\java.exe")
    ap.add_argument("--cache-dir", default=Path("ai-sandbox/sim-cache"), type=Path)
    ap.add_argument("--out-dir", type=Path)
    ap.add_argument("--force-depth", action="store_true")
    args = ap.parse_args()

    use_real = bool(args.rec)
    if not use_real and (args.scene is None or not args.paths):
        raise SystemExit("Pass either --rec <dir|name|all> OR both --scene and --paths.")

    t_start = time.perf_counter()
    entities = [e.strip().lower() for e in args.entities.split(",") if e.strip()]
    configs = build_configs(args.max_configs)

    scene: dict[str, Any] | None = None
    feeds: list[tuple[str, Path, dict[str, np.ndarray], list[dict[str, Any]] | None, float | None]] = []

    if use_real:
        rec_dirs = resolve_rec_dirs(args.rec, args.sim_in)
        title = f"rec:{','.join(d.name for d in rec_dirs)}"
        source_mode = "real"
        ref_mode = "real_smooth"
        for rd in rec_dirs:
            cache, meta = load_recording_feed(rd)
            feeds.append((rd.name, rd, cache, meta["plane_snapshots"], meta["floorY"]))
        default_tag = f"sweep_rec_{datetime.now().strftime('%Y%m%d_%H%M%S')}"
    else:
        assert args.scene is not None and args.paths is not None
        scene = json.loads(args.scene.read_text(encoding="utf-8"))
        title = str(scene["name"])
        source_mode = "synthetic"
        ref_mode = "gt"
        path_files = [Path(p.strip()) for p in args.paths.split(",") if p.strip()]
        for pf in path_files:
            npz_path, feed_dir = generate_cache(args.scene, pf, args.cache_dir, args.noise_seed, args.force_depth)
            with np.load(npz_path) as data:
                cache = {k: data[k] for k in data.files}
            feeds.append((pf.stem, feed_dir, cache, None, float(scene.get("floorY", -1.0))))
        default_tag = f"sweep_{scene['name']}_{datetime.now().strftime('%Y%m%d_%H%M%S')}"

    out_dir = args.out_dir if args.out_dir is not None else (Path("ai-sandbox/sim-out") / default_tag)
    out_dir.mkdir(parents=True, exist_ok=True)
    traces_root = out_dir / "traces"
    traces_root.mkdir(parents=True, exist_ok=True)

    # 1. Run SimRunner --batch per feed
    for feed_name, feed_dir, _, _, _ in feeds:
        jobs_file = out_dir / f"jobs_{feed_name}.txt"
        lines: list[str] = []
        for cid, cfg in configs:
            tcsv = tuning_to_csv(cfg)
            for ent in entities:
                job_out = traces_root / f"{cid}__{feed_name}__{ent}"
                lines.append(
                    f"{ent}|{args.mode}|{args.difficulty}|{args.seed}|true|true|{tcsv}|{job_out.as_posix()}"
                )
        jobs_file.write_text("\n".join(lines) + "\n", encoding="utf-8")

        cmd = [
            args.java_bin,
            "-cp",
            str(args.classes_dir),
            "SimRunner",
            "--feed",
            str(feed_dir),
            "--batch",
            str(jobs_file),
            "--no-drawlist",
        ]
        res = subprocess.run(cmd, capture_output=True, text=True, check=False)
        if res.returncode != 0:
            raise RuntimeError(f"SimRunner batch failed ({feed_name}):\n{res.stdout}\n{res.stderr}")
        print(res.stdout.strip())
        jobs_file.unlink(missing_ok=True)

    # 2. Evaluate all traces with metrics.py
    rows: list[dict[str, Any]] = []
    for cid, cfg in configs:
        per_run: list[dict[str, Any]] = []
        for feed_name, _, cache, plane_snaps, floor_y in feeds:
            for ent in entities:
                trace_path = traces_root / f"{cid}__{feed_name}__{ent}" / "trace.csv"
                m = evaluate_trace(
                    trace_path,
                    scene,
                    cache,
                    entity=ent,
                    wall_phase_enabled=True,
                    occlusion_margin_mm=int(cfg["occlusionMarginMm"]),
                    max_depth_m=float(cfg["maxDepthMeters"]),
                    plane_snapshots=plane_snaps,
                    floor_y_override=floor_y,
                )
                per_run.append(m)
        agg = aggregate_metrics(per_run)
        row: dict[str, Any] = {"id": cid}
        row.update(agg)
        row.update(cfg)
        rows.append(row)

    rows_sorted = sorted(rows, key=lambda r: (r["score"], -r["occ_ok_pct"], r.get("inside_pct") or 0.0))
    baseline = next(r for r in rows if r["id"] == "baseline")
    top3 = rows_sorted[:3]

    # Clean up non-top3 / non-baseline trace folders to save disk space
    keep_ids = {"baseline"} | {r["id"] for r in top3}
    for child in traces_root.iterdir():
        if child.is_dir():
            cid = child.name.split("__", 1)[0]
            if cid not in keep_ids:
                shutil.rmtree(child, ignore_errors=True)

    # 3. Write results.csv
    csv_cols = [
        "id", "score", "inside_pct", "wall_inside_pct", "avoid_pct", "wall_state_pct",
        "false_avoid_pct", "foot_gap_mm_mean", "floor_clip_pct", "jerk_count", "max_dv",
        "occ_ok_pct", "occ_bad_pct", "depth_hole_pct", "frames",
    ] + list(DEFAULTS.keys())
    results_csv = out_dir / "results.csv"
    with results_csv.open("w", newline="", encoding="utf-8") as fh:
        wr = csv.DictWriter(fh, fieldnames=csv_cols)
        wr.writeheader()
        for r in rows_sorted:
            wr.writerow({c: ("" if r.get(c) is None else r.get(c, "")) for c in csv_cols})

    # 4. Write metrics.json and top3.md
    elapsed = time.perf_counter() - t_start
    feed_names = [f[0] for f in feeds]
    metrics_json = out_dir / "metrics.json"
    metrics_json.write_text(
        json.dumps(
            {
                "source": source_mode,
                "refMode": ref_mode,
                "scene": scene["name"] if scene else None,
                "feeds": feed_names,
                "paths": feed_names,
                "entities": entities,
                "mode": args.mode,
                "difficulty": args.difficulty,
                "seed": args.seed,
                "noiseSeed": None if use_real else args.noise_seed,
                "totalConfigs": len(configs),
                "elapsedSec": round(elapsed, 2),
                "baseline": baseline,
                "top3": top3,
            },
            indent=2,
        ),
        encoding="utf-8",
    )

    top3_md = out_dir / "top3.md"
    top3_md.write_text(
        format_top3_md(
            title,
            source_mode,
            ref_mode,
            feed_names,
            entities,
            len(configs),
            elapsed,
            baseline,
            top3,
        ),
        encoding="utf-8",
    )

    print(f"[sweep] Done in {elapsed:.2f}s | results={results_csv} | top3={top3_md}")


if __name__ == "__main__":
    main()
