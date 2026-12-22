#!/usr/bin/env python3
"""Hardware-accelerated OpenGL video renderer for tools/sim (Stage 5).

Replays SimRunner drawlist.jsonl using a desktop GLSL 330 core adaptation of
ArPbrShader.java (unit sphere 14x18, torus 30x10, procedural 128x128 chitin &
metal-hex textures, PASS 2 alpha-blend/depthMask, ARCore depth occlusion via
u_UvBL/TL/BR/TR + u_MarginMm + u_MaxDepthMm + u_ColorCorrection).

Supports both backgrounds:
  - Synthetic scene (scene.json + depth.npz): lit 3D room geometry + grid floor
  - Real DEV -> REC recording (frames/NNNN.jpg): camera JPEG backdrop

Overlays:
  - Dedicated top HUD caption bar (rank, config, metrics, params, live state)
  - Bottom-left colorized depth inset (shows real/synthetic holes & distances)
  - Bottom-right top-down XZ mini-radar (scene/planes + camera + entity trail)

Encodes H.264 MP4 directly via ffmpeg stdin pipe (no temp frame files).
"""

from __future__ import annotations

import argparse
import csv
import json
import math
import shutil
import subprocess
import time
from pathlib import Path
from typing import Any

import moderngl
import numpy as np
from PIL import Image, ImageDraw, ImageFont

# ---------------------------------------------------------------------------
# Shaders (GLSL 330 core adaptation of app/.../ArPbrShader.java)
# ---------------------------------------------------------------------------

PBR_VERT = """
#version 330 core
uniform mat4 u_Mvp;
uniform mat4 u_Mv;
in vec3 a_Position;
in vec3 a_Normal;
in vec2 a_TexCoord;
out vec3 v_ViewNormal;
out vec3 v_ViewPos;
out vec4 v_ClipPos;
out vec2 v_TexCoord;
void main() {
    vec4 vp = u_Mv * vec4(a_Position, 1.0);
    v_ViewPos = vp.xyz;
    v_ViewNormal = normalize((u_Mv * vec4(a_Normal, 0.0)).xyz);
    v_ClipPos = u_Mvp * vec4(a_Position, 1.0);
    v_TexCoord = a_TexCoord;
    gl_Position = v_ClipPos;
}
"""

PBR_FRAG = """
#version 330 core
uniform vec4 u_BaseColor;
uniform float u_Emissive;
uniform float u_Roughness;
uniform int u_PbrMode;
uniform int u_UseTexture;
uniform sampler2D u_AlbedoTex;
uniform vec4 u_ColorCorrection;
uniform int u_UseDepth;
uniform sampler2D u_DepthMmTex;
uniform float u_MarginMm;
uniform float u_MaxDepthMm;
uniform vec2 u_UvBL;
uniform vec2 u_UvTL;
uniform vec2 u_UvBR;
uniform vec2 u_UvTR;
in vec3 v_ViewNormal;
in vec3 v_ViewPos;
in vec4 v_ClipPos;
in vec2 v_TexCoord;
out vec4 fragColor;

void main() {
    float alpha = u_BaseColor.a;
    if (u_UseDepth == 1) {
        vec2 ndc = v_ClipPos.xy / max(0.0001, v_ClipPos.w);
        vec2 s = ndc * 0.5 + 0.5;
        vec2 bot = mix(u_UvBL, u_UvBR, s.x);
        vec2 top = mix(u_UvTL, u_UvTR, s.x);
        vec2 depthUv = mix(bot, top, s.y);
        float realMm = texture(u_DepthMmTex, clamp(depthUv, 0.0, 1.0)).r;
        float virtMm = -v_ViewPos.z * 1000.0;
        if (realMm > 200.0 && realMm < u_MaxDepthMm && virtMm > 600.0) {
            float diff = realMm - virtMm;
            float vis = smoothstep(-u_MarginMm, -u_MarginMm * 0.35, diff);
            alpha *= vis;
            if (alpha < 0.04) discard;
        }
    }
    vec3 albedo = u_BaseColor.rgb;
    if (u_PbrMode == 1 && u_UseTexture == 1) {
        vec3 tex = texture(u_AlbedoTex, v_TexCoord).rgb;
        albedo *= mix(vec3(1.0), tex * 1.45, 0.78);
    }
    vec3 n = normalize(v_ViewNormal);
    vec3 l = normalize(vec3(0.35, 0.78, 0.52));
    vec3 v = normalize(-v_ViewPos);
    float ndotl = max(0.20, dot(n, l));
    vec3 h = normalize(l + v);
    float shininess = mix(64.0, 12.0, clamp(u_Roughness, 0.0, 1.0));
    float spec = pow(max(0.0, dot(n, h)), shininess) * mix(0.85, 0.22, u_Roughness);
    float fresnel = pow(1.0 - max(0.0, dot(n, v)), 3.2);
    vec3 rim = (u_PbrMode == 1) ? (vec3(0.45, 0.52, 0.62) * fresnel * 0.55) : vec3(0.0);
    vec3 safeLight = max(u_ColorCorrection.rgb, vec3(0.55));
    vec3 lit = (albedo * ndotl + vec3(spec) + rim) * safeLight;
    vec3 finalRgb = mix(lit, albedo * 1.45, u_Emissive);
    fragColor = vec4(clamp(finalRgb, 0.0, 1.0), alpha);
}
"""

BG_QUAD_VERT = """
#version 330 core
in vec2 a_Pos;
in vec2 a_Uv;
out vec2 v_Uv;
void main() {
    v_Uv = a_Uv;
    gl_Position = vec4(a_Pos, 0.0, 1.0);
}
"""

BG_QUAD_FRAG = """
#version 330 core
uniform sampler2D u_BgTex;
uniform int u_FlipY;
in vec2 v_Uv;
out vec4 fragColor;
void main() {
    vec2 uv = (u_FlipY == 1) ? vec2(v_Uv.x, 1.0 - v_Uv.y) : v_Uv;
    fragColor = vec4(texture(u_BgTex, uv).rgb, 1.0);
}
"""

SCENE_VERT = """
#version 330 core
uniform mat4 u_Mvp;
uniform mat4 u_Model;
in vec3 a_Position;
in vec3 a_Normal;
out vec3 v_WorldPos;
out vec3 v_WorldNormal;
void main() {
    vec4 wp = u_Model * vec4(a_Position, 1.0);
    v_WorldPos = wp.xyz;
    v_WorldNormal = normalize(mat3(u_Model) * a_Normal);
    gl_Position = u_Mvp * vec4(a_Position, 1.0);
}
"""

SCENE_FRAG = """
#version 330 core
uniform vec3 u_Color;
uniform int u_IsFloor;
in vec3 v_WorldPos;
in vec3 v_WorldNormal;
out vec4 fragColor;
void main() {
    vec3 col = u_Color;
    if (u_IsFloor == 1) {
        vec2 g = floor(v_WorldPos.xz * 2.0);
        float chk = mod(g.x + g.y, 2.0);
        col = mix(vec3(0.24, 0.25, 0.28), vec3(0.31, 0.32, 0.36), chk);
        vec2 line = abs(fract(v_WorldPos.xz - 0.5) - 0.5) / max(fwidth(v_WorldPos.xz), vec2(0.002));
        float grid = 1.0 - min(min(line.x, line.y), 1.0);
        col = mix(col, vec3(0.45, 0.48, 0.54), grid * 0.35);
    }
    vec3 n = normalize(v_WorldNormal);
    vec3 l = normalize(vec3(0.35, 0.82, 0.45));
    float diff = 0.48 + 0.52 * max(0.0, dot(n, l));
    fragColor = vec4(col * diff, 1.0);
}
"""

TUNING_KEYS = [
    "wallMargin", "wallFrontMargin", "wallBackDepth", "wallRayTolerance",
    "depthTriggerDiff", "thinTriggerDiff", "minSafeDist", "obstacleClearance",
    "occlusionMarginMm", "maxDepthMeters",
]

DEFAULT_TUNING: dict[str, Any] = {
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

# ---------------------------------------------------------------------------
# Procedural geometry & textures (exact match to ArMonster3D / ArDrone3D / ArPbrShader)
# ---------------------------------------------------------------------------

def build_unit_sphere(stacks: int = 14, slices: int = 18) -> tuple[np.ndarray, np.ndarray]:
    verts: list[float] = []
    idx: list[int] = []
    for i in range(stacks + 1):
        vf = i / stacks
        phi = math.pi * vf
        sin_p, cos_p = math.sin(phi), math.cos(phi)
        for j in range(slices + 1):
            uf = j / slices
            th = 2.0 * math.pi * uf
            nx = sin_p * math.cos(th)
            ny = cos_p
            nz = sin_p * math.sin(th)
            verts.extend((nx, ny, nz, nx, ny, nz, uf * 2.0, vf * 2.0))
    row = slices + 1
    for i in range(stacks):
        for j in range(slices):
            a = i * row + j
            b = (i + 1) * row + j
            c = (i + 1) * row + j + 1
            d = i * row + j + 1
            idx.extend((a, b, d, b, c, d))
    return np.asarray(verts, dtype="f4"), np.asarray(idx, dtype="u4")


def build_torus(major_segs: int = 30, minor_segs: int = 10, r_major: float = 1.0, r_minor: float = 0.062) -> tuple[np.ndarray, np.ndarray]:
    verts: list[float] = []
    idx: list[int] = []
    for i in range(major_segs + 1):
        uf = i / major_segs
        u = 2.0 * math.pi * uf
        cos_u, sin_u = math.cos(u), math.sin(u)
        for j in range(minor_segs + 1):
            vf = j / minor_segs
            w = 2.0 * math.pi * vf
            cos_w, sin_w = math.cos(w), math.sin(w)
            px = (r_major + r_minor * cos_w) * cos_u
            py = r_minor * sin_w
            pz = (r_major + r_minor * cos_w) * sin_u
            nx, ny, nz = cos_w * cos_u, sin_w, cos_w * sin_u
            verts.extend((px, py, pz, nx, ny, nz, uf * 4.0, vf))
    row = minor_segs + 1
    for i in range(major_segs):
        for j in range(minor_segs):
            a = i * row + j
            b = (i + 1) * row + j
            c = (i + 1) * row + j + 1
            d = i * row + j + 1
            idx.extend((a, b, d, b, c, d))
    return np.asarray(verts, dtype="f4"), np.asarray(idx, dtype="u4")


def build_unit_box() -> np.ndarray:
    faces = [
        ((0, 0, 1), [(-0.5, -0.5, 0.5), (0.5, -0.5, 0.5), (0.5, 0.5, 0.5), (-0.5, 0.5, 0.5)]),
        ((0, 0, -1), [(0.5, -0.5, -0.5), (-0.5, -0.5, -0.5), (-0.5, 0.5, -0.5), (0.5, 0.5, -0.5)]),
        ((1, 0, 0), [(0.5, -0.5, 0.5), (0.5, -0.5, -0.5), (0.5, 0.5, -0.5), (0.5, 0.5, 0.5)]),
        ((-1, 0, 0), [(-0.5, -0.5, -0.5), (-0.5, -0.5, 0.5), (-0.5, 0.5, 0.5), (-0.5, 0.5, -0.5)]),
        ((0, 1, 0), [(-0.5, 0.5, 0.5), (0.5, 0.5, 0.5), (0.5, 0.5, -0.5), (-0.5, 0.5, -0.5)]),
        ((0, -1, 0), [(-0.5, -0.5, -0.5), (0.5, -0.5, -0.5), (0.5, -0.5, 0.5), (-0.5, -0.5, 0.5)]),
    ]
    verts: list[float] = []
    for n, quad in faces:
        for t in (0, 1, 2, 0, 2, 3):
            verts.extend((*quad[t], *n))
    return np.asarray(verts, dtype="f4")


def build_unit_cylinder(segs: int = 16) -> np.ndarray:
    """Unit cylinder centered at origin: radius=1, height=1 (y in [-0.5, 0.5])."""
    verts: list[float] = []
    for i in range(segs):
        a0 = 2.0 * math.pi * i / segs
        a1 = 2.0 * math.pi * (i + 1) / segs
        c0, s0 = math.cos(a0), math.sin(a0)
        c1, s1 = math.cos(a1), math.sin(a1)
        # Side quad
        verts.extend((c0, -0.5, s0, c0, 0.0, s0))
        verts.extend((c1, -0.5, s1, c1, 0.0, s1))
        verts.extend((c1, 0.5, s1, c1, 0.0, s1))
        verts.extend((c0, -0.5, s0, c0, 0.0, s0))
        verts.extend((c1, 0.5, s1, c1, 0.0, s1))
        verts.extend((c0, 0.5, s0, c0, 0.0, s0))
        # Top cap
        verts.extend((0.0, 0.5, 0.0, 0.0, 1.0, 0.0))
        verts.extend((c1, 0.5, s1, 0.0, 1.0, 0.0))
        verts.extend((c0, 0.5, s0, 0.0, 1.0, 0.0))
    return np.asarray(verts, dtype="f4")


def make_chitin_texture() -> np.ndarray:
    sz = 128
    y, x = np.mgrid[0:sz, 0:sz].astype(np.float32)
    u = x / sz
    v = y / sz
    ridge = np.sin(u * 38.0 + np.sin(v * 18.0) * 1.5) * 0.5 + 0.5
    grain = np.sin(x * 0.73 + y * 1.19) * 0.5 + 0.5
    r = np.clip(135.0 + ridge * 55.0 + grain * 25.0, 0, 255).astype(np.uint8)
    g = np.clip(125.0 + ridge * 40.0 + grain * 20.0, 0, 255).astype(np.uint8)
    b = np.clip(155.0 + ridge * 60.0 + grain * 25.0, 0, 255).astype(np.uint8)
    a = np.full((sz, sz), 255, dtype=np.uint8)
    return np.stack((r, g, b, a), axis=-1)


def make_metal_hex_texture() -> np.ndarray:
    sz = 128
    y, x = np.mgrid[0:sz, 0:sz]
    seam = ((x % 32) < 2) | ((y % 32) < 2)
    brush = np.sin(y.astype(np.float32) * 1.85 + np.sin(x.astype(np.float32) * 0.15)) * 18.0
    base = np.where(seam, 82.0, 185.0 + brush)
    r = np.clip(base - 10.0, 40, 255).astype(np.uint8)
    g = np.clip(base, 40, 255).astype(np.uint8)
    b = np.clip(base + 18.0, 40, 255).astype(np.uint8)
    a = np.full((sz, sz), 255, dtype=np.uint8)
    return np.stack((r, g, b, a), axis=-1)


def mat_mul_col(a: np.ndarray, b: np.ndarray) -> np.ndarray:
    """Multiply two OpenGL column-major 4x4 matrices stored flat."""
    return (b.reshape(4, 4) @ a.reshape(4, 4)).reshape(16).astype(np.float32)


def make_model_trs(tx: float, ty: float, tz: float, sx: float, sy: float, sz: float) -> np.ndarray:
    m = np.zeros(16, dtype=np.float32)
    m[0], m[5], m[10], m[15] = sx, sy, sz, 1.0
    m[12], m[13], m[14] = tx, ty, tz
    return m


# ---------------------------------------------------------------------------
# Colorized depth thumbnail & HUD helpers
# ---------------------------------------------------------------------------

def colorize_depth(depth_mm: np.ndarray, max_mm: float = 4000.0) -> np.ndarray:
    """Map uint16 depth_mm [H, W] -> RGB uint8 thumbnail. Holes (0) are dark magenta."""
    valid = depth_mm > 0
    norm = np.clip(depth_mm.astype(np.float32) / max(100.0, max_mm), 0.0, 1.0)
    # Near = warm yellow/red, mid = teal, far = deep blue
    t = 1.0 - norm
    r = np.clip(255.0 * np.clip(t * 2.0 - 0.35, 0.0, 1.0), 0, 255)
    g = np.clip(255.0 * np.sin(t * math.pi), 0, 255)
    b = np.clip(255.0 * np.clip(1.2 - t * 1.4, 0.0, 1.0), 0, 255)
    rgb = np.stack((r, g, b), axis=-1).astype(np.uint8)
    rgb[~valid] = (28, 8, 30)
    return rgb


def load_font(size: int, bold: bool = False) -> ImageFont.FreeTypeFont | ImageFont.ImageFont:
    candidates = (
        [r"C:\Windows\Fonts\arialbd.ttf", r"C:\Windows\Fonts\segoeuib.ttf", r"C:\Windows\Fonts\arial.ttf"]
        if bold
        else [r"C:\Windows\Fonts\arial.ttf", r"C:\Windows\Fonts\segoeui.ttf"]
    )
    for path in candidates:
        if Path(path).is_file():
            try:
                return ImageFont.truetype(path, size=size)
            except OSError:
                continue
    return ImageFont.load_default()


def load_trace_rows(trace_path: Path) -> list[dict[str, Any]]:
    rows: list[dict[str, Any]] = []
    with trace_path.open("r", encoding="utf-8") as fh:
        rd = csv.DictReader(fh)
        for r in rd:
            rows.append({
                "idx": int(r["idx"]),
                "ts_s": float(r["ts_s"]),
                "entX": float(r["entX"]),
                "entY": float(r["entY"]),
                "entZ": float(r["entZ"]),
                "state": r["state"],
                "obstacleState": r["obstacleState"],
                "virtDistM": float(r["virtDistM"]),
                "realDistM": float(r["realDistM"]),
            })
    return rows


def load_feed_for_render(
    rec_dir: Path | None,
    npz_path: Path | None,
) -> dict[str, Any]:
    if rec_dir is not None:
        manifest = json.loads((rec_dir / "manifest.json").read_text(encoding="utf-8"))
        dw, dh = int(manifest["depthW"]), int(manifest["depthH"])
        n_exp = int(manifest["frames"])
        fps = float(manifest.get("fps", 12.0))
        raw = np.fromfile(rec_dir / "depth.bin", dtype="<u2")
        n = min(n_exp, int(raw.size // (dw * dh)))
        depth_mm = raw[: n * dw * dh].reshape((n, dh, dw))
        cam_pos, cam_fwd, view_mat, proj_mat, ts_s = [], [], [], [], []
        with (rec_dir / "poses.csv").open("r", encoding="utf-8") as fh:
            rd = csv.reader(fh)
            next(rd, None)
            for row in rd:
                if len(row) < 52 or len(ts_s) >= n:
                    continue
                ts_s.append(float(row[1]))
                cam_pos.append([float(row[2]), float(row[3]), float(row[4])])
                cam_fwd.append([float(row[5]), float(row[6]), float(row[7])])
                view_mat.append([float(v) for v in row[8:24]])
                proj_mat.append([float(v) for v in row[24:40]])
        planes_path = rec_dir / "planes.json"
        planes: list[dict[str, Any]] = []
        if planes_path.is_file():
            raw_p = json.loads(planes_path.read_text(encoding="utf-8"))
            if isinstance(raw_p, list):
                planes = raw_p
            elif isinstance(raw_p, dict):
                planes = raw_p.get("planes", [])
        return {
            "kind": "real",
            "dir": rec_dir,
            "fps": fps,
            "frames": min(n, len(ts_s)),
            "ts_s": np.asarray(ts_s, dtype=np.float32),
            "cam_pos": np.asarray(cam_pos, dtype=np.float32),
            "cam_fwd": np.asarray(cam_fwd, dtype=np.float32),
            "view_mat": np.asarray(view_mat, dtype=np.float32),
            "proj_mat": np.asarray(proj_mat, dtype=np.float32),
            "depth_mm": depth_mm[: len(ts_s)],
            "planes": planes,
            "floorY": float(manifest.get("floorY", -1.0)),
            "zone": str(manifest.get("zone", rec_dir.name)),
        }

    assert npz_path is not None
    with np.load(npz_path) as data:
        ts_s = data["timestamps_s"]
        fps = float(1.0 / np.median(np.diff(ts_s))) if len(ts_s) > 1 else 30.0
        return {
            "kind": "synthetic",
            "dir": npz_path.parent,
            "fps": max(5.0, min(60.0, round(fps))),
            "frames": len(ts_s),
            "ts_s": ts_s.astype(np.float32),
            "cam_pos": data["cam_pos"].astype(np.float32),
            "cam_fwd": data["cam_fwd"].astype(np.float32),
            "view_mat": data["view_mat"].astype(np.float32),
            "proj_mat": data["proj_mat"].astype(np.float32),
            "depth_mm": data["depth_mm"],
            "planes": [],
            "floorY": None,
            "zone": npz_path.stem,
        }


# ---------------------------------------------------------------------------
# Mini-radar renderer (top-down XZ)
# ---------------------------------------------------------------------------

class MiniRadar:
    def __init__(
        self,
        size: int,
        scene: dict[str, Any] | None,
        cam_pos: np.ndarray,
        trace_rows: list[dict[str, Any]],
        planes: list[dict[str, Any]],
    ) -> None:
        self.size = size
        self.scene = scene
        self.planes = planes

        xs = list(cam_pos[:, 0]) + [r["entX"] for r in trace_rows]
        zs = list(cam_pos[:, 2]) + [r["entZ"] for r in trace_rows]
        if scene:
            for z in scene.get("zones", []):
                b = z.get("bounds", [])
                if len(b) == 4:
                    xs.extend((b[0], b[2]))
                    zs.extend((b[1], b[3]))
        if not xs:
            xs, zs = [-2.5, 2.5], [-3.0, 1.0]
        cx = 0.5 * (min(xs) + max(xs))
        cz = 0.5 * (min(zs) + max(zs))
        span = max(max(xs) - min(xs), max(zs) - min(zs), 2.5) * 1.25
        self.min_x = cx - span * 0.5
        self.max_x = cx + span * 0.5
        self.min_z = cz - span * 0.5
        self.max_z = cz + span * 0.5
        self.scale = (size - 16) / max(0.5, span)
        self.cx = cx
        self.cz = cz
        self.base = self._build_base()

    def _to_px(self, wx: float, wz: float) -> tuple[float, float]:
        px = self.size * 0.5 + (wx - self.cx) * self.scale
        py = self.size * 0.5 + (wz - self.cz) * self.scale
        return (px, py)

    def _build_base(self) -> Image.Image:
        img = Image.new("RGBA", (self.size, self.size), (12, 16, 22, 200))
        dr = ImageDraw.Draw(img)
        # Subtle border & 1m grid
        for gx in range(math.floor(self.min_x), math.ceil(self.max_x) + 1):
            x0, y0 = self._to_px(gx, self.min_z)
            x1, y1 = self._to_px(gx, self.max_z)
            dr.line((x0, y0, x1, y1), fill=(45, 58, 74, 110), width=1)
        for gz in range(math.floor(self.min_z), math.ceil(self.max_z) + 1):
            x0, y0 = self._to_px(self.min_x, gz)
            x1, y1 = self._to_px(self.max_x, gz)
            dr.line((x0, y0, x1, y1), fill=(45, 58, 74, 110), width=1)

        if self.scene:
            for p in self.scene.get("primitives", []):
                ptype = p.get("type")
                if ptype == "plane_v":
                    c = p["center"]
                    w = float(p["size"][0])
                    n = p["normal"]
                    if abs(n[2]) >= abs(n[0]):
                        p0 = self._to_px(c[0] - w * 0.5, c[2])
                        p1 = self._to_px(c[0] + w * 0.5, c[2])
                    else:
                        p0 = self._to_px(c[0], c[2] - w * 0.5)
                        p1 = self._to_px(c[0], c[2] + w * 0.5)
                    dr.line((p0, p1), fill=(180, 195, 220, 230), width=3)
                elif ptype == "box":
                    c, s = p["center"], p["size"]
                    p0 = self._to_px(c[0] - s[0] * 0.5, c[2] - s[2] * 0.5)
                    p1 = self._to_px(c[0] + s[0] * 0.5, c[2] + s[2] * 0.5)
                    col = (145, 115, 78, 195) if p.get("isTable") else (105, 128, 152, 185)
                    dr.rectangle((p0, p1), fill=col, outline=(210, 220, 235, 210), width=1)
                elif ptype == "cyl":
                    b = p["base"]
                    r_px = max(2.0, float(p["radius"]) * self.scale)
                    px, py = self._to_px(b[0], b[2])
                    dr.ellipse((px - r_px, py - r_px, px + r_px, py + r_px), fill=(215, 175, 95, 225))
        dr.rectangle((0, 0, self.size - 1, self.size - 1), outline=(95, 120, 150, 220), width=1)
        return img

    def draw(
        self,
        ts_s: float,
        cam_x: float,
        cam_z: float,
        fwd_x: float,
        fwd_z: float,
        trail: list[tuple[float, float]],
        ent_x: float,
        ent_z: float,
        obs_state: str,
    ) -> Image.Image:
        img = self.base.copy()
        dr = ImageDraw.Draw(img)

        # Draw latest real planes snapshot if recording has planes.json
        if not self.scene and self.planes:
            best_ts = None
            for pl in self.planes:
                pt = float(pl.get("ts_s", 0.0))
                if pt <= ts_s + 0.01 and (best_ts is None or pt > best_ts):
                    best_ts = pt
            if best_ts is not None:
                for pl in self.planes:
                    if abs(float(pl.get("ts_s", 0.0)) - best_ts) > 0.05:
                        continue
                    ptype = pl.get("type", "")
                    c = pl.get("center", [0, 0, 0])
                    axes = pl.get("axes", [1, 0, 0, 0, 1, 0, 0, 0, 1])
                    hx = float(pl.get("halfX", 0.4))
                    hz = float(pl.get("halfZ", 0.4))
                    if ptype == "WALL" and len(axes) >= 9:
                        ux, uz = float(axes[0]), float(axes[2])
                        p0 = self._to_px(c[0] - ux * hx, c[2] - uz * hx)
                        p1 = self._to_px(c[0] + ux * hx, c[2] + uz * hx)
                        dr.line((p0, p1), fill=(195, 140, 255, 220), width=2)
                    elif ptype == "TABLE":
                        p0 = self._to_px(c[0] - hx, c[2] - hz)
                        p1 = self._to_px(c[0] + hx, c[2] + hz)
                        dr.rectangle((p0, p1), fill=(130, 105, 70, 130), outline=(225, 185, 120, 200), width=1)

        # Trail
        if len(trail) >= 2:
            pts = [self._to_px(tx, tz) for tx, tz in trail]
            dr.line(pts, fill=(80, 220, 255, 175), width=2)

        # Camera + FOV cone
        fl = math.hypot(fwd_x, fwd_z)
        fx, fz = (fwd_x / fl, fwd_z / fl) if fl > 0.01 else (0.0, -1.0)
        rx, rz = -fz, fx
        cx, cy = self._to_px(cam_x, cam_z)
        cone_len = 0.85
        cone_w = cone_len * 0.55
        p_l = self._to_px(cam_x + fx * cone_len - rx * cone_w, cam_z + fz * cone_len - rz * cone_w)
        p_r = self._to_px(cam_x + fx * cone_len + rx * cone_w, cam_z + fz * cone_len + rz * cone_w)
        dr.polygon(((cx, cy), p_l, p_r), fill=(110, 200, 255, 58), outline=(140, 215, 255, 145))
        dr.ellipse((cx - 3.5, cy - 3.5, cx + 3.5, cy + 3.5), fill=(245, 250, 255, 255))

        # Entity marker colored by obstacleState
        obs_up = obs_state.upper()
        if "WALL" in obs_up:
            ecol = (210, 110, 255, 255)
        elif "AVOID" in obs_up or "TURN" in obs_up or "PUSH" in obs_up:
            ecol = (255, 155, 45, 255)
        else:
            ecol = (65, 235, 125, 255)
        ex, ey = self._to_px(ent_x, ent_z)
        dr.ellipse((ex - 5, ey - 5, ex + 5, ey + 5), fill=ecol, outline=(255, 255, 255, 230), width=1)
        return img


# ---------------------------------------------------------------------------
# OpenGL Video Encoder
# ---------------------------------------------------------------------------

def render_mp4(
    ctx: moderngl.Context,
    trace_path: Path,
    drawlist_path: Path,
    feed: dict[str, Any],
    scene: dict[str, Any] | None,
    out_mp4: Path,
    title_label: str,
    entity_name: str,
    metrics_summary: dict[str, Any] | None,
    tuning: dict[str, Any],
    width: int = 480,
    view_height: int = 640,
    header_height: int = 96,
    max_frames: int = 0,
    crf: int = 22,
) -> float:
    t0 = time.perf_counter()
    trace_rows = load_trace_rows(trace_path)
    total_avail = min(len(trace_rows), int(feed["frames"]))
    n_frames = min(total_avail, max_frames) if max_frames > 0 else total_avail
    if n_frames <= 0:
        raise ValueError(f"No frames to render for {out_mp4}")

    out_height = view_height + header_height
    if out_height % 2 != 0:
        out_height += 1
    out_mp4.parent.mkdir(parents=True, exist_ok=True)

    # Framebuffer & programs
    fbo = ctx.simple_framebuffer((width, view_height), components=3)
    bg_color_tex = ctx.texture((width, view_height), 3)
    bg_color_tex.filter = (moderngl.LINEAR, moderngl.LINEAR)
    bg_depth_rb = ctx.depth_renderbuffer((width, view_height))
    bg_fbo = ctx.framebuffer(color_attachments=[bg_color_tex], depth_attachment=bg_depth_rb)
    pbr_prog = ctx.program(vertex_shader=PBR_VERT, fragment_shader=PBR_FRAG)
    bg_prog = ctx.program(vertex_shader=BG_QUAD_VERT, fragment_shader=BG_QUAD_FRAG)
    scene_prog = ctx.program(vertex_shader=SCENE_VERT, fragment_shader=SCENE_FRAG)

    # Entity meshes
    sph_v, sph_i = build_unit_sphere(14, 18)
    tor_v, tor_i = build_torus(30, 10, 1.0, 0.062)
    sph_vbo = ctx.buffer(sph_v.tobytes())
    sph_ibo = ctx.buffer(sph_i.tobytes())
    sph_vao = ctx.vertex_array(pbr_prog, [(sph_vbo, "3f 3f 2f", "a_Position", "a_Normal", "a_TexCoord")], sph_ibo)
    tor_vbo = ctx.buffer(tor_v.tobytes())
    tor_ibo = ctx.buffer(tor_i.tobytes())
    tor_vao = ctx.vertex_array(pbr_prog, [(tor_vbo, "3f 3f 2f", "a_Position", "a_Normal", "a_TexCoord")], tor_ibo)

    # Procedural 128x128 albedo textures (chitin=1, metalHex=2)
    chitin_rgba = make_chitin_texture()
    metal_rgba = make_metal_hex_texture()
    chitin_tex = ctx.texture((128, 128), 4, chitin_rgba.tobytes())
    chitin_tex.filter = (moderngl.LINEAR, moderngl.LINEAR)
    chitin_tex.repeat_x = True
    chitin_tex.repeat_y = True
    metal_tex = ctx.texture((128, 128), 4, metal_rgba.tobytes())
    metal_tex.filter = (moderngl.LINEAR, moderngl.LINEAR)
    metal_tex.repeat_x = True
    metal_tex.repeat_y = True
    albedo_textures = {1: chitin_tex, 2: metal_tex}

    # Background fullscreen quad (row 0 = top of image -> v=0 at ndc.y=+1)
    quad_data = np.asarray([
        -1.0, -1.0, 0.0, 1.0,
         1.0, -1.0, 1.0, 1.0,
        -1.0,  1.0, 0.0, 0.0,
         1.0,  1.0, 1.0, 0.0,
    ], dtype="f4")
    quad_vbo = ctx.buffer(quad_data.tobytes())
    quad_vao = ctx.vertex_array(bg_prog, [(quad_vbo, "2f 2f", "a_Pos", "a_Uv")])

    # Synthetic scene meshes
    box_vbo = ctx.buffer(build_unit_box().tobytes())
    box_vao = ctx.vertex_array(scene_prog, [(box_vbo, "3f 3f", "a_Position", "a_Normal")])
    cyl_vbo = ctx.buffer(build_unit_cylinder(16).tobytes())
    cyl_vao = ctx.vertex_array(scene_prog, [(cyl_vbo, "3f 3f", "a_Position", "a_Normal")])

    # Dynamic depth texture (R32F exact mm) & optional JPEG background texture
    dh, dw = int(feed["depth_mm"].shape[1]), int(feed["depth_mm"].shape[2])
    depth_tex = ctx.texture((dw, dh), 1, dtype="f4")
    depth_tex.filter = (moderngl.NEAREST, moderngl.NEAREST)
    depth_tex.repeat_x = False
    depth_tex.repeat_y = False
    bg_tex: moderngl.Texture | None = None

    # Static HUD fonts & radar
    font_title = load_font(15, bold=True)
    font_sub = load_font(12, bold=False)
    font_small = load_font(11, bold=False)
    radar = MiniRadar(128, scene, feed["cam_pos"], trace_rows[:n_frames], feed["planes"])
    depth_thumb_w = 112
    depth_thumb_h = max(56, round(depth_thumb_w * dh / max(1, dw)))
    max_depth_mm = float(tuning.get("maxDepthMeters", 3.5)) * 1000.0
    pbr_prog["u_MaxDepthMm"].value = max_depth_mm
    pbr_prog["u_PbrMode"].value = 1
    pbr_prog["u_DepthMmTex"].value = 1
    pbr_prog["u_AlbedoTex"].value = 2
    bg_prog["u_BgTex"].value = 0

    # Pre-format static header lines
    line1 = f"{title_label} | {entity_name.upper()}"
    if metrics_summary:
        ins = f"{metrics_summary['inside_pct']:.1f}%" if metrics_summary.get("inside_pct") is not None else "-"
        line2 = (
            f"score {metrics_summary['score']:.2f} | in {ins} | fAv {metrics_summary['false_avoid_pct']:.2f}% | "
            f"clip {metrics_summary['floor_clip_pct']:.1f}% | occ {metrics_summary['occ_ok_pct']:.1f}% | jk {metrics_summary['jerk_count']}"
        )
    else:
        line2 = "Direct render (no sweep summary)"
    line3 = (
        f"mMm={tuning.get('occlusionMarginMm', 350)} dDiff={tuning.get('depthTriggerDiff', 0.14)} "
        f"thin={tuning.get('thinTriggerDiff', 0.24)} clr={tuning.get('obstacleClearance', 0.28)} "
        f"maxD={tuning.get('maxDepthMeters', 3.5)}"
    )

    # Pre-build synthetic scene drawables
    scene_items: list[tuple[moderngl.VertexArray, np.ndarray, tuple[float, float, float], int]] = []
    if scene is not None:
        fy = float(scene.get("floorY", -1.0))
        scene_items.append((box_vao, make_model_trs(0.0, fy - 0.02, -1.0, 14.0, 0.04, 14.0), (0.28, 0.30, 0.34), 1))
        for p in scene.get("primitives", []):
            ptype = p.get("type")
            if ptype == "plane_v":
                c, s, n = p["center"], p["size"], p["normal"]
                if abs(n[2]) >= abs(n[0]):
                    m = make_model_trs(c[0], c[1], c[2], s[0], s[1], 0.05)
                else:
                    m = make_model_trs(c[0], c[1], c[2], 0.05, s[1], s[0])
                scene_items.append((box_vao, m, (0.56, 0.58, 0.63), 0))
            elif ptype == "box":
                c, s = p["center"], p["size"]
                col = (0.55, 0.41, 0.27) if p.get("isTable") else (0.38, 0.46, 0.56)
                scene_items.append((box_vao, make_model_trs(c[0], c[1], c[2], s[0], s[1], s[2]), col, 0))
            elif ptype == "cyl":
                b = p["base"]
                r = float(p["radius"])
                h = float(p["height"])
                scene_items.append((cyl_vao, make_model_trs(b[0], b[1] + h * 0.5, b[2], r, h, r), (0.72, 0.58, 0.34), 0))

    # Start ffmpeg pipe
    fps = float(feed["fps"])
    ff_cmd = [
        "ffmpeg", "-y", "-loglevel", "error",
        "-f", "rawvideo", "-pix_fmt", "rgb24",
        "-s", f"{width}x{out_height}",
        "-r", f"{fps:.3f}",
        "-i", "-",
        "-c:v", "libx264", "-pix_fmt", "yuv420p",
        "-crf", str(crf), "-preset", "fast",
        "-movflags", "+faststart",
        str(out_mp4),
    ]
    proc = subprocess.Popen(ff_cmd, stdin=subprocess.PIPE, stderr=subprocess.PIPE)
    assert proc.stdin is not None

    trail: list[tuple[float, float]] = []
    frames_dir = feed["dir"] / "frames"

    try:
        with drawlist_path.open("r", encoding="utf-8") as dl_fh:
            for idx in range(n_frames):
                raw_line = dl_fh.readline()
                if not raw_line:
                    break
                dl = json.loads(raw_line)
                tr = trace_rows[idx]

                # Upload current frame depth
                cur_depth = feed["depth_mm"][idx]
                depth_tex.write(cur_depth.astype(np.float32).tobytes())
                has_depth = bool(np.any(cur_depth > 200))

                # Draw synthetic 3D scene into bg_fbo (so its depth buffer never pollutes entity occlusion)
                if feed["kind"] != "real" and scene_items:
                    bg_fbo.use()
                    ctx.viewport = (0, 0, width, view_height)
                    bg_fbo.clear(0.14, 0.17, 0.22, depth=1.0)
                    ctx.enable(moderngl.DEPTH_TEST)
                    ctx.disable(moderngl.BLEND)
                    ctx.depth_mask = True
                    vp = mat_mul_col(feed["proj_mat"][idx], feed["view_mat"][idx])
                    for vao, model_m, col, is_floor in scene_items:
                        mvp = mat_mul_col(vp, model_m)
                        scene_prog["u_Model"].write(model_m.tobytes())
                        scene_prog["u_Mvp"].write(mvp.tobytes())
                        scene_prog["u_Color"].value = col
                        scene_prog["u_IsFloor"].value = is_floor
                        vao.render(moderngl.TRIANGLES)

                # Clear main framebuffer once (color + depth=1.0), then blit background with depth test OFF
                fbo.use()
                ctx.viewport = (0, 0, width, view_height)
                fbo.clear(0.11, 0.13, 0.16, depth=1.0)
                ctx.disable(moderngl.DEPTH_TEST | moderngl.BLEND)
                ctx.depth_mask = False

                if feed["kind"] == "real":
                    jpg_path = frames_dir / f"{idx:04d}.jpg"
                    if jpg_path.is_file():
                        with Image.open(jpg_path) as jim:
                            jrgb = jim.convert("RGB")
                            if bg_tex is None or bg_tex.size != jrgb.size:
                                if bg_tex is not None:
                                    bg_tex.release()
                                bg_tex = ctx.texture(jrgb.size, 3, jrgb.tobytes())
                                bg_tex.filter = (moderngl.LINEAR, moderngl.LINEAR)
                            else:
                                bg_tex.write(jrgb.tobytes())
                        bg_prog["u_FlipY"].value = 0
                        bg_tex.use(0)
                        quad_vao.render(moderngl.TRIANGLE_STRIP)
                elif scene_items:
                    bg_prog["u_FlipY"].value = 1
                    bg_color_tex.use(0)
                    quad_vao.render(moderngl.TRIANGLE_STRIP)

                ctx.depth_mask = True

                # Replay drawlist.jsonl
                cc = dl.get("colorCorrection", [1.0, 1.0, 1.0, 1.0])
                uvc = dl.get("uvCorners", [0, 1, 0, 0, 1, 1, 1, 0])
                is_lunge = ("ОБЛИЧЧЯ" in tr["state"]) or ("ТАРАН" in tr["state"])
                pbr_prog["u_ColorCorrection"].value = (float(cc[0]), float(cc[1]), float(cc[2]), float(cc[3]))
                pbr_prog["u_UseDepth"].value = 1 if (has_depth and not is_lunge) else 0
                pbr_prog["u_UvBL"].value = (float(uvc[0]), float(uvc[1]))
                pbr_prog["u_UvTL"].value = (float(uvc[2]), float(uvc[3]))
                pbr_prog["u_UvBR"].value = (float(uvc[4]), float(uvc[5]))
                pbr_prog["u_UvTR"].value = (float(uvc[6]), float(uvc[7]))
                depth_tex.use(1)

                ctx.enable(moderngl.DEPTH_TEST)
                ctx.blend_func = (moderngl.SRC_ALPHA, moderngl.ONE_MINUS_SRC_ALPHA)

                for call in dl.get("calls", []):
                    if call.get("blend", 0) == 1:
                        ctx.enable(moderngl.BLEND)
                    else:
                        ctx.disable(moderngl.BLEND)
                    ctx.depth_mask = bool(call.get("depthMask", 1))
                    pbr_prog["u_Mv"].write(np.asarray(call["mv"], dtype="f4").tobytes())
                    pbr_prog["u_Mvp"].write(np.asarray(call["mvp"], dtype="f4").tobytes())
                    c = call["color"]
                    pbr_prog["u_BaseColor"].value = (float(c[0]), float(c[1]), float(c[2]), float(c[3]))
                    pbr_prog["u_Emissive"].value = float(call.get("emissive", 0.0))
                    pbr_prog["u_Roughness"].value = float(call.get("roughness", 0.2))
                    pbr_prog["u_MarginMm"].value = float(call.get("marginMm", 350.0))
                    use_tex = int(call.get("useTex", 0))
                    tex_id = int(call.get("texId", 0))
                    if use_tex == 1 and tex_id in albedo_textures:
                        albedo_textures[tex_id].use(2)
                        pbr_prog["u_UseTexture"].value = 1
                    else:
                        pbr_prog["u_UseTexture"].value = 0
                    vao = tor_vao if call.get("mesh") == "torus" else sph_vao
                    vao.render(moderngl.TRIANGLES)

                ctx.depth_mask = True
                ctx.disable(moderngl.BLEND)

                # Readback (flip Y from OpenGL bottom-left to image top-left)
                fb_bytes = fbo.read(components=3)
                view_arr = np.frombuffer(fb_bytes, dtype=np.uint8).reshape((view_height, width, 3))
                view_img = Image.fromarray(np.flipud(view_arr), mode="RGB")

                # Composite onto output canvas with top HUD bar
                canvas = Image.new("RGB", (width, out_height), (16, 20, 26))
                canvas.paste(view_img, (0, header_height))
                dr = ImageDraw.Draw(canvas)

                # Header text
                dr.text((10, 6), line1, fill=(240, 246, 255), font=font_title)
                dr.text((10, 26), line2, fill=(175, 225, 200), font=font_sub)
                dr.text((10, 44), line3, fill=(170, 185, 210), font=font_small)

                diff_str = (
                    f"{(tr['realDistM'] - tr['virtDistM']) * 1000:+.0f}mm"
                    if tr["realDistM"] > 0.05
                    else "hole"
                )
                obs_txt = tr["obstacleState"]
                obs_col = (
                    (220, 130, 255) if "WALL" in obs_txt.upper()
                    else (255, 175, 60) if ("AVOID" in obs_txt.upper() or "TURN" in obs_txt.upper())
                    else (110, 235, 145)
                )
                live_line = f"f{idx:04d}/{n_frames} {tr['ts_s']:5.1f}s | {obs_txt} | v={tr['virtDistM']:.2f}m r={tr['realDistM']:.2f}m ({diff_str})"
                dr.text((10, 61), live_line, fill=obs_col, font=font_small)
                dr.text((10, 77), tr["state"][:58], fill=(225, 228, 236), font=font_small)
                dr.line((0, header_height - 1, width, header_height - 1), fill=(62, 74, 92), width=1)

                # Bottom-left depth inset
                d_rgb = colorize_depth(cur_depth, max_mm=max(3500.0, max_depth_mm))
                d_im = Image.fromarray(d_rgb, mode="RGB").resize((depth_thumb_w, depth_thumb_h), Image.Resampling.NEAREST)
                dy = out_height - depth_thumb_h - 8
                canvas.paste(d_im, (8, dy))
                dr.rectangle((7, dy - 1, 8 + depth_thumb_w, dy + depth_thumb_h), outline=(110, 130, 160), width=1)
                dr.text((11, dy + 2), "DEPTH", fill=(235, 240, 250), font=font_small)

                # Bottom-right mini-radar
                trail.append((tr["entX"], tr["entZ"]))
                if len(trail) > 48:
                    trail = trail[-48:]
                cp = feed["cam_pos"][idx]
                cf = feed["cam_fwd"][idx]
                r_im = radar.draw(
                    tr["ts_s"], float(cp[0]), float(cp[2]), float(cf[0]), float(cf[2]),
                    trail, tr["entX"], tr["entZ"], obs_txt,
                )
                rx = width - radar.size - 8
                ry = out_height - radar.size - 8
                canvas.paste(r_im, (rx, ry), r_im)

                proc.stdin.write(canvas.tobytes())
    finally:
        proc.stdin.close()
        stderr_out = proc.stderr.read().decode("utf-8", errors="replace") if proc.stderr else ""
        rc = proc.wait()
        for obj in (sph_vao, tor_vao, quad_vao, box_vao, cyl_vao, sph_vbo, sph_ibo, tor_vbo, tor_ibo,
                    quad_vbo, box_vbo, cyl_vbo, chitin_tex, metal_tex, depth_tex, fbo, bg_fbo,
                    bg_color_tex, bg_depth_rb, pbr_prog, bg_prog, scene_prog):
            obj.release()
        if bg_tex is not None:
            bg_tex.release()
        if rc != 0:
            raise RuntimeError(f"ffmpeg failed (exit {rc}): {stderr_out}")

    return time.perf_counter() - t0


# ---------------------------------------------------------------------------
# Sweep integration
# ---------------------------------------------------------------------------

def render_from_sweep_dir(args: argparse.Namespace) -> None:
    out_dir: Path = args.out_dir
    metrics_path = out_dir / "metrics.json"
    if not metrics_path.is_file():
        raise FileNotFoundError(f"metrics.json not found in {out_dir}")
    meta = json.loads(metrics_path.read_text(encoding="utf-8"))

    source = meta.get("source", "synthetic")
    baseline = meta["baseline"]
    top3 = meta["top3"]
    feeds_all: list[str] = meta.get("feeds") or meta.get("paths") or []
    entities_all: list[str] = meta.get("entities", ["spider"])
    mode = meta.get("mode", "ai")
    diff = meta.get("difficulty", "medium")
    seed = int(meta.get("seed", 42))

    # Select configs
    sel = args.video.strip().lower()
    if sel == "top3":
        chosen = [(f"P{i}", r) for i, r in enumerate(top3, start=1)]
    elif sel == "top1":
        chosen = [("P1", top3[0])]
    elif sel == "baseline":
        chosen = [("Base", baseline)]
    elif sel == "all":
        chosen = [("Base", baseline)] + [(f"P{i}", r) for i, r in enumerate(top3, start=1)]
    else:
        raise ValueError(f"Unsupported --video selector: {args.video} (use top1|top3|baseline|all)")

    # Select entities
    entities = (
        [e.strip().lower() for e in args.entities.split(",") if e.strip()]
        if args.entities
        else entities_all
    )

    # Select feeds
    if args.video_feed:
        if args.video_feed.lower() == "all":
            chosen_feeds = feeds_all
        else:
            chosen_feeds = [f for f in feeds_all if args.video_feed in f]
            if not chosen_feeds:
                raise ValueError(f"--video-feed '{args.video_feed}' not found in {feeds_all}")
    else:
        chosen_feeds = feeds_all[: max(1, args.video_feeds)]

    scene: dict[str, Any] | None = None
    if source == "synthetic":
        scene_path = args.scene
        if scene_path is None:
            cand = Path(__file__).parent / "scenes" / f"{meta.get('scene', 'room_test')}.json"
            if cand.is_file():
                scene_path = cand
        if scene_path is not None and scene_path.is_file():
            scene = json.loads(scene_path.read_text(encoding="utf-8"))

    videos_dir = out_dir / "videos"
    tmp_jobs_root = out_dir / "_video_jobs"
    videos_dir.mkdir(parents=True, exist_ok=True)
    tmp_jobs_root.mkdir(parents=True, exist_ok=True)

    ctx = moderngl.create_standalone_context()
    print(f"[render] GL={ctx.info.get('GL_RENDERER')} | video={sel} | configs={len(chosen)} | feeds={chosen_feeds} | entities={entities}")

    try:
        for feed_name in chosen_feeds:
            if source == "real":
                rec_dir = args.sim_in / feed_name
                feed = load_feed_for_render(rec_dir=rec_dir, npz_path=None)
                feed_arg_dir = rec_dir
            else:
                scene_name = meta.get("scene", "room_test")
                noise_seed = meta.get("noiseSeed", 101)
                cache_stem = f"{scene_name}_{feed_name}_s{noise_seed}"
                npz_path = args.cache_dir / f"{cache_stem}.npz"
                feed_arg_dir = args.cache_dir / cache_stem
                if not npz_path.is_file() or not feed_arg_dir.is_dir():
                    raise FileNotFoundError(f"Synthetic cache not found: {npz_path} / {feed_arg_dir}")
                feed = load_feed_for_render(rec_dir=None, npz_path=npz_path)

            # Run SimRunner --batch WITH drawlist for chosen configs only
            job_lines: list[str] = []
            job_entries: list[tuple[str, dict[str, Any], str, Path]] = []
            for rank, cfg in chosen:
                tcsv = ",".join(f"{k}={cfg.get(k, DEFAULT_TUNING[k])}" for k in TUNING_KEYS)
                for ent in entities:
                    job_out = tmp_jobs_root / f"{rank}_{cfg['id']}__{feed_name}__{ent}"
                    job_lines.append(f"{ent}|{mode}|{diff}|{seed}|true|true|{tcsv}|{job_out.as_posix()}")
                    job_entries.append((rank, cfg, ent, job_out))

            jobs_file = tmp_jobs_root / f"jobs_{feed_name}.txt"
            jobs_file.write_text("\n".join(job_lines) + "\n", encoding="utf-8")
            cmd = [
                args.java_bin, "-cp", str(args.classes_dir),
                "SimRunner", "--feed", str(feed_arg_dir),
                "--batch", str(jobs_file),
            ]
            res = subprocess.run(cmd, capture_output=True, text=True, check=False)
            if res.returncode != 0:
                raise RuntimeError(f"SimRunner drawlist batch failed:\n{res.stdout}\n{res.stderr}")
            print(f"[render] {res.stdout.strip()}")

            # Encode each MP4
            for rank, cfg, ent, job_out in job_entries:
                safe_feed = feed_name.replace(" ", "_")
                mp4_name = f"{rank}_{cfg['id']}_{safe_feed}_{ent}.mp4"
                out_mp4 = videos_dir / mp4_name
                tuning = {k: cfg.get(k, DEFAULT_TUNING[k]) for k in TUNING_KEYS}
                dt = render_mp4(
                    ctx=ctx,
                    trace_path=job_out / "trace.csv",
                    drawlist_path=job_out / "drawlist.jsonl",
                    feed=feed,
                    scene=scene,
                    out_mp4=out_mp4,
                    title_label=f"{rank} {cfg['id']} ({feed['zone']})",
                    entity_name=ent,
                    metrics_summary=cfg,
                    tuning=tuning,
                    width=args.width,
                    view_height=args.view_height,
                    max_frames=args.max_frames,
                    crf=args.crf,
                )
                sz_mb = out_mp4.stat().st_size / (1024 * 1024)
                print(f"[render] Saved {out_mp4} ({sz_mb:.2f} MB in {dt:.1f}s)")
    finally:
        ctx.release()
        if not args.keep_drawlist and tmp_jobs_root.is_dir():
            shutil.rmtree(tmp_jobs_root, ignore_errors=True)


def render_direct(args: argparse.Namespace) -> None:
    scene = json.loads(args.scene.read_text(encoding="utf-8")) if args.scene else None
    feed = load_feed_for_render(rec_dir=args.rec, npz_path=args.npz)
    ctx = moderngl.create_standalone_context()
    try:
        dt = render_mp4(
            ctx=ctx,
            trace_path=args.trace,
            drawlist_path=args.drawlist,
            feed=feed,
            scene=scene,
            out_mp4=args.out,
            title_label=args.title or args.out.stem,
            entity_name=args.entity or "entity",
            metrics_summary=None,
            tuning=DEFAULT_TUNING,
            width=args.width,
            view_height=args.view_height,
            max_frames=args.max_frames,
            crf=args.crf,
        )
        sz_mb = args.out.stat().st_size / (1024 * 1024)
        print(f"[render] Saved {args.out} ({sz_mb:.2f} MB in {dt:.1f}s)")
    finally:
        ctx.release()


def main() -> None:
    ap = argparse.ArgumentParser(description="OpenGL (moderngl) video renderer for tools/sim drawlist.")
    ap.add_argument("--out-dir", type=Path, help="Sweep output dir containing metrics.json.")
    ap.add_argument("--video", default="top3", help="Sweep selector: top1 | top3 | baseline | all.")
    ap.add_argument("--video-feed", default="", help="Specific feed name substring or 'all'.")
    ap.add_argument("--video-feeds", default=1, type=int, help="Max feeds when --video-feed omitted.")
    ap.add_argument("--entities", default="", help="Override entities (comma-separated, e.g. spider).")
    ap.add_argument("--scene", type=Path, help="Scene JSON for synthetic background/radar.")
    ap.add_argument("--cache-dir", default=Path("ai-sandbox/sim-cache"), type=Path)
    ap.add_argument("--sim-in", default=Path("ai-sandbox/sim-in"), type=Path)
    ap.add_argument("--classes-dir", default=Path("build/sim/classes"), type=Path)
    ap.add_argument("--java-bin", default=r"C:\Program Files\Android\Android Studio\jbr\bin\java.exe")
    ap.add_argument("--keep-drawlist", action="store_true")

    # Direct single-run mode
    ap.add_argument("--trace", type=Path)
    ap.add_argument("--drawlist", type=Path)
    ap.add_argument("--rec", type=Path)
    ap.add_argument("--npz", type=Path)
    ap.add_argument("--out", type=Path)
    ap.add_argument("--title", default="")
    ap.add_argument("--entity", default="")

    # Common encode options
    ap.add_argument("--width", default=480, type=int)
    ap.add_argument("--view-height", default=640, type=int)
    ap.add_argument("--max-frames", default=0, type=int, help="0 = render all frames.")
    ap.add_argument("--crf", default=22, type=int)
    args = ap.parse_args()

    if args.out_dir is not None:
        render_from_sweep_dir(args)
    elif args.trace and args.drawlist and args.out and (args.rec or args.npz):
        render_direct(args)
    else:
        raise SystemExit("Pass --out-dir <sweep_dir> OR (--trace --drawlist --out and --rec|--npz).")


if __name__ == "__main__":
    main()
