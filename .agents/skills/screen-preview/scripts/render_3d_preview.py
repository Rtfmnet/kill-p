import argparse
import math
import os
import time
import numpy as np
from PIL import Image, ImageOps


def mat4_identity():
    return np.eye(4, dtype=np.float32)


def mat4_translate(x, y, z):
    m = np.eye(4, dtype=np.float32)
    m[0, 3] = x
    m[1, 3] = y
    m[2, 3] = z
    return m


def mat4_scale(sx, sy, sz):
    m = np.eye(4, dtype=np.float32)
    m[0, 0] = sx
    m[1, 1] = sy
    m[2, 2] = sz
    return m


def mat4_rotate_x(deg):
    rad = math.radians(deg)
    c, s = math.cos(rad), math.sin(rad)
    m = np.eye(4, dtype=np.float32)
    m[1, 1], m[1, 2] = c, -s
    m[2, 1], m[2, 2] = s, c
    return m


def mat4_rotate_y(deg):
    rad = math.radians(deg)
    c, s = math.cos(rad), math.sin(rad)
    m = np.eye(4, dtype=np.float32)
    m[0, 0], m[0, 2] = c, s
    m[2, 0], m[2, 2] = -s, c
    return m


def mat4_rotate_z(deg):
    rad = math.radians(deg)
    c, s = math.cos(rad), math.sin(rad)
    m = np.eye(4, dtype=np.float32)
    m[0, 0], m[0, 1] = c, -s
    m[1, 0], m[1, 1] = s, c
    return m


def make_chitin_texture(sz=128):
    """Exact port of ArPbrShader.uploadChitinTexture()."""
    y, x = np.mgrid[0:sz, 0:sz].astype(np.float32)
    u = x / sz
    v = y / sz
    ridge = np.sin(u * 38.0 + np.sin(v * 18.0) * 1.5) * 0.5 + 0.5
    grain = np.sin(x * 0.73 + y * 1.19) * 0.5 + 0.5
    r = np.clip(135.0 + ridge * 55.0 + grain * 25.0, 0, 255) / 255.0
    g = np.clip(125.0 + ridge * 40.0 + grain * 20.0, 0, 255) / 255.0
    b = np.clip(155.0 + ridge * 60.0 + grain * 25.0, 0, 255) / 255.0
    return np.stack([r, g, b], axis=-1).astype(np.float32)


def make_metal_hex_texture(sz=128):
    """Exact port of ArPbrShader.uploadMetalHexTexture()."""
    y, x = np.mgrid[0:sz, 0:sz].astype(np.float32)
    seam = ((x % 32) < 2) | ((y % 32) < 2)
    brush = np.sin(y * 1.85 + np.sin(x * 0.15)) * 18.0
    base = np.where(seam, 82.0, 185.0 + brush)
    r = np.clip(base - 10.0, 40, 255) / 255.0
    g = np.clip(base, 40, 255) / 255.0
    b = np.clip(base + 18.0, 40, 255) / 255.0
    return np.stack([r, g, b], axis=-1).astype(np.float32)


def build_spider_parts(x, y, z, yaw_deg, floor_y, leg_phase=0.6, lunge_pose=False):
    """Exact port of ArMonster3D.draw() geometry, materials, and contact shadows."""
    body_scale = 0.72
    bob = math.sin(leg_phase * 0.9) * 0.008
    crouch = -0.04 if lunge_pose else 0.0
    model = mat4_translate(x, y + bob + crouch, z) @ mat4_rotate_y(yaw_deg) @ mat4_scale(body_scale, body_scale, body_scale)

    r_body, g_body, b_body = 0.13, 0.11, 0.16
    opaque = []

    def add_local(lx, ly, lz, rx, ry, rz, sx, sy, sz, rgba, emissive, rough, use_tex):
        m = model @ mat4_translate(lx, ly, lz)
        if ry != 0.0:
            m = m @ mat4_rotate_y(ry)
        if rx != 0.0:
            m = m @ mat4_rotate_x(rx)
        if rz != 0.0:
            m = m @ mat4_rotate_z(rz)
        m = m @ mat4_scale(sx, sy, sz)
        opaque.append((m, rgba, emissive, rough, use_tex))

    # Abdomen + crimson hourglass/stripe
    add_local(0.0, 0.06, -0.14, 0, 0, 0, 0.115, 0.098, 0.14, (r_body, g_body, b_body, 1.0), 0.0, 0.25, "chitin")
    add_local(0.0, 0.152, -0.14, 0, 0, 0, 0.032, 0.015, 0.058, (0.90, 0.08, 0.12, 1.0), 0.55, 0.20, None)

    # Cephalothorax
    add_local(0.0, 0.03, 0.04, 0, 0, 0, 0.088, 0.075, 0.098, (r_body * 1.15, g_body * 1.15, b_body * 1.2, 1.0), 0.0, 0.25, "chitin")

    # 6 Glowing crimson eyes
    eye_glow = 1.0 if lunge_pose else 0.90
    add_local(-0.035, 0.055, 0.124, 0, 0, 0, 0.019, 0.019, 0.016, (1.0, 0.12, 0.12, 1.0), eye_glow, 0.10, None)
    add_local(0.035, 0.055, 0.124, 0, 0, 0, 0.019, 0.019, 0.016, (1.0, 0.12, 0.12, 1.0), eye_glow, 0.10, None)
    add_local(-0.064, 0.048, 0.106, 0, 0, 0, 0.012, 0.012, 0.012, (1.0, 0.18, 0.14, 1.0), eye_glow, 0.10, None)
    add_local(0.064, 0.048, 0.106, 0, 0, 0, 0.012, 0.012, 0.012, (1.0, 0.18, 0.14, 1.0), eye_glow, 0.10, None)
    add_local(-0.018, 0.082, 0.118, 0, 0, 0, 0.009, 0.009, 0.009, (1.0, 0.22, 0.18, 1.0), eye_glow, 0.10, None)
    add_local(0.018, 0.082, 0.118, 0, 0, 0, 0.009, 0.009, 0.009, (1.0, 0.22, 0.18, 1.0), eye_glow, 0.10, None)

    # Snapping fangs
    fang_spread = 0.044 if lunge_pose else 0.026
    add_local(-fang_spread, -0.01, 0.136, 25.0, 0, 0, 0.014, 0.044, 0.014, (0.94, 0.90, 0.84, 1.0), 0.15, 0.20, None)
    add_local(fang_spread, -0.01, 0.136, 25.0, 0, 0, 0.014, 0.044, 0.014, (0.94, 0.90, 0.84, 1.0), 0.15, 0.20, None)

    # 8 Articulated 3D legs
    z_offs = [0.08, 0.025, -0.03, -0.085]
    yaw_spread = [48.0, 16.0, -18.0, -52.0]
    for side in (-1, 1):
        for i in range(4):
            phase = leg_phase + i * 1.6 + (0.0 if side > 0 else math.pi)
            lift = math.sin(phase) * 14.0
            swing = math.cos(phase) * 10.0
            add_local(
                side * 0.13, 0.09 + lift * 0.0015, z_offs[i] + swing * 0.002,
                0.0, side * yaw_spread[i] + swing, side * (-34.0 + lift * 0.6),
                0.105, 0.019, 0.019,
                (r_body, g_body, b_body, 1.0), 0.0, 0.25, "chitin",
            )
            add_local(
                side * 0.205, 0.115 + lift * 0.0018, z_offs[i] * 1.32 + swing * 0.0025,
                0.0, 0.0, 0.0, 0.022, 0.022, 0.022,
                (r_body * 1.3, g_body * 1.3, b_body * 1.35, 1.0), 0.0, 0.20, "chitin",
            )
            add_local(
                side * 0.245, -0.01 + lift * 0.0012, z_offs[i] * 1.65 + swing * 0.003,
                0.0, side * yaw_spread[i] + swing, side * (62.0 - lift * 0.4),
                0.125, 0.014, 0.014,
                (r_body * 0.9, g_body * 0.9, b_body * 0.9, 1.0), 0.0, 0.25, "chitin",
            )

    # Pass 2: Soft layered contact shadows
    shadows = [
        (mat4_translate(x, floor_y + 0.006, z) @ mat4_scale(0.20, 0.003, 0.20), (0.0, 0.0, 0.0, 0.50), 1.0, 1.0, None),
        (mat4_translate(x, floor_y + 0.004, z) @ mat4_scale(0.30, 0.002, 0.30), (0.0, 0.0, 0.0, 0.22), 1.0, 1.0, None),
    ]
    return opaque, shadows


def render_ellipsoids_pbr(w, h, view_mat, fov_y_deg, opaque_parts, shadow_parts, textures, color_corr):
    """Exact analytic ray-ellipsoid renderer implementing ArPbrShader.java fragment math."""
    aspect = w / float(h)
    tan_half_y = math.tan(math.radians(fov_y_deg) * 0.5)
    tan_half_x = tan_half_y * aspect

    # Precompute view-space ray directions for every pixel
    xs = (np.arange(w, dtype=np.float32) + 0.5) / w * 2.0 - 1.0
    ys = 1.0 - (np.arange(h, dtype=np.float32) + 0.5) / h * 2.0
    gx, gy = np.meshgrid(xs * tan_half_x, ys * tan_half_y)
    # Ray in view space: origin = (0,0,0), dir = normalize(gx, gy, -1)
    inv_len = 1.0 / np.sqrt(gx * gx + gy * gy + 1.0)
    rd_x = gx * inv_len
    rd_y = gy * inv_len
    rd_z = -inv_len

    z_buf = np.full((h, w), np.inf, dtype=np.float32)
    color_buf = np.zeros((h, w, 4), dtype=np.float32)

    light_dir = np.array([0.35, 0.78, 0.52], dtype=np.float32)
    light_dir /= np.linalg.norm(light_dir)
    rim_col = np.array([0.45, 0.52, 0.62], dtype=np.float32)
    cc = np.array(color_corr, dtype=np.float32)

    # 8 unit-cube corners to get tight 2D screen bounding box for each ellipsoid
    corners = np.array([[sx, sy, sz, 1.0] for sx in (-1, 1) for sy in (-1, 1) for sz in (-1, 1)], dtype=np.float32).T

    def trace_pass(parts, is_blend):
        for world_m, rgba, emissive, rough, tex_name in parts:
            mv = view_mat @ world_m
            # Project bounding box to screen
            c_view = mv @ corners
            if np.all(c_view[2, :] >= -0.05):
                continue
            cz = np.minimum(c_view[2, :], -0.05)
            cx = (c_view[0, :] / (-cz)) / tan_half_x
            cy = (c_view[1, :] / (-cz)) / tan_half_y
            x0 = max(0, int(math.floor((cx.min() * 0.5 + 0.5) * w)) - 2)
            x1 = min(w, int(math.ceil((cx.max() * 0.5 + 0.5) * w)) + 2)
            y0 = max(0, int(math.floor((0.5 - cy.max() * 0.5) * h)) - 2)
            y1 = min(h, int(math.ceil((0.5 - cy.min() * 0.5) * h)) + 2)
            if x0 >= x1 or y0 >= y1:
                continue

            inv_mv = np.linalg.inv(mv).astype(np.float32)
            inv_mv3 = inv_mv[:3, :3]
            ro_local = inv_mv[:3, 3]  # origin (0,0,0) in local space

            sub_dx = rd_x[y0:y1, x0:x1]
            sub_dy = rd_y[y0:y1, x0:x1]
            sub_dz = rd_z[y0:y1, x0:x1]

            # Transform ray directions to ellipsoid local unit-sphere space
            ldx = inv_mv3[0, 0] * sub_dx + inv_mv3[0, 1] * sub_dy + inv_mv3[0, 2] * sub_dz
            ldy = inv_mv3[1, 0] * sub_dx + inv_mv3[1, 1] * sub_dy + inv_mv3[1, 2] * sub_dz
            ldz = inv_mv3[2, 0] * sub_dx + inv_mv3[2, 1] * sub_dy + inv_mv3[2, 2] * sub_dz

            a = ldx * ldx + ldy * ldy + ldz * ldz
            b = ldx * ro_local[0] + ldy * ro_local[1] + ldz * ro_local[2]
            c = float(np.dot(ro_local, ro_local) - 1.0)
            disc = b * b - a * c

            hit = disc >= 0.0
            if not np.any(hit):
                continue

            sqrt_d = np.sqrt(np.maximum(disc, 0.0))
            t_hit = (-b - sqrt_d) / np.maximum(a, 1e-8)
            sub_z = z_buf[y0:y1, x0:x1]
            mask = hit & (t_hit > 0.05) & (t_hit < sub_z)
            if not np.any(mask):
                continue

            # Compute hit position in local unit-sphere space
            t_m = t_hit[mask]
            plx = ro_local[0] + ldx[mask] * t_m
            ply = ro_local[1] + ldy[mask] * t_m
            plz = ro_local[2] + ldz[mask] * t_m

            # View-space hit position
            vpx = sub_dx[mask] * t_m
            vpy = sub_dy[mask] * t_m
            vpz = sub_dz[mask] * t_m

            # Geometric normal in view space via inverse-transpose of upper 3x3
            n_mat = inv_mv3.T
            vnx = n_mat[0, 0] * plx + n_mat[0, 1] * ply + n_mat[0, 2] * plz
            vny = n_mat[1, 0] * plx + n_mat[1, 1] * ply + n_mat[1, 2] * plz
            vnz = n_mat[2, 0] * plx + n_mat[2, 1] * ply + n_mat[2, 2] * plz
            n_len = np.sqrt(vnx * vnx + vny * vny + vnz * vnz) + 1e-8
            vnx /= n_len
            vny /= n_len
            vnz /= n_len

            # Albedo + procedural texture
            albedo = np.broadcast_to(np.array(rgba[:3], dtype=np.float32), (t_m.shape[0], 3)).copy()
            if tex_name is not None and tex_name in textures:
                tex = textures[tex_name]
                tsz = tex.shape[0]
                u = (np.arctan2(plz, plx) / (2.0 * math.pi) + 0.5) * 2.0
                v = (np.arccos(np.clip(ply, -1.0, 1.0)) / math.pi) * 2.0
                tx = (u * tsz).astype(np.int32) % tsz
                ty = (v * tsz).astype(np.int32) % tsz
                tex_rgb = tex[ty, tx]
                albedo *= (1.0 - 0.78) + 0.78 * (tex_rgb * 1.45)

            # Exact ArPbrShader.java lighting equations
            v_len = np.sqrt(vpx * vpx + vpy * vpy + vpz * vpz) + 1e-8
            vx = -vpx / v_len
            vy = -vpy / v_len
            vz = -vpz / v_len

            ndotl = np.maximum(0.20, vnx * light_dir[0] + vny * light_dir[1] + vnz * light_dir[2])
            hx = light_dir[0] + vx
            hy = light_dir[1] + vy
            hz = light_dir[2] + vz
            h_len = np.sqrt(hx * hx + hy * hy + hz * hz) + 1e-8
            hx /= h_len
            hy /= h_len
            hz /= h_len

            ndoth = np.maximum(0.0, vnx * hx + vny * hy + vnz * hz)
            shininess = 64.0 * (1.0 - rough) + 12.0 * rough
            spec = np.power(ndoth, shininess) * (0.85 * (1.0 - rough) + 0.22 * rough)

            ndotv = np.maximum(0.0, vnx * vx + vny * vy + vnz * vz)
            fresnel = np.power(1.0 - ndotv, 3.2)
            rim = rim_col[None, :] * (fresnel * 0.55)[:, None]

            lit = (albedo * ndotl[:, None] + spec[:, None] + rim) * cc[None, :]
            final_rgb = np.clip(lit * (1.0 - emissive) + (albedo * 1.45) * emissive, 0.0, 1.0)

            alpha_val = rgba[3]
            sub_col = color_buf[y0:y1, x0:x1]
            if not is_blend:
                sub_z[mask] = t_m
                sub_col[mask, :3] = final_rgb
                sub_col[mask, 3] = alpha_val
            else:
                # Porter-Duff source-over blending under opaque Z-buffer
                dst = sub_col[mask]
                out_a = alpha_val + dst[:, 3] * (1.0 - alpha_val)
                safe_a = np.maximum(out_a, 1e-6)
                out_rgb = (final_rgb * alpha_val + dst[:, :3] * dst[:, 3:4] * (1.0 - alpha_val)) / safe_a[:, None]
                sub_col[mask, :3] = out_rgb
                sub_col[mask, 3] = out_a

    trace_pass(opaque_parts, is_blend=False)
    trace_pass(shadow_parts, is_blend=True)
    return color_buf


def main():
    t0 = time.perf_counter()
    parser = argparse.ArgumentParser(description="Exact OpenGL-parity 3D PBR Creature Renderer")
    parser.add_argument("--backdrop", default=".agents/skills/screen-preview/assets/room_backdrop.jpg")
    parser.add_argument("--out", default="ai-sandbox/preview_3d_spider.png")
    parser.add_argument("--closeup-out", default="ai-sandbox/preview_3d_spider_closeup.png")
    parser.add_argument("--width", type=int, default=540)
    parser.add_argument("--height", type=int, default=1200)
    parser.add_argument("--dist", type=float, default=1.45, help="Spider distance in meters from camera")
    parser.add_argument("--yaw", type=float, default=-22.0, help="Spider yaw in degrees")
    args = parser.parse_args()

    os.makedirs(os.path.dirname(os.path.abspath(args.out)), exist_ok=True)

    # Load photorealistic room backdrop
    bg = ImageOps.fit(Image.open(args.backdrop).convert("RGBA"), (args.width, args.height),
                      method=Image.Resampling.LANCZOS, centering=(0.5, 0.5))

    textures = {
        "chitin": make_chitin_texture(128),
        "metal_hex": make_metal_hex_texture(128),
    }

    # Camera looking slightly downward (-20 deg pitch) matching room_backdrop.jpg perspective
    cam_pitch = -20.0
    view_mat = mat4_rotate_x(-cam_pitch)
    # Place spider right on the woven rug in front of the wooden coffee table
    floor_y = -0.82
    spider_y = floor_y + 0.145 * 0.72
    opaque, shadows = build_spider_parts(0.05, spider_y, -args.dist, args.yaw, floor_y, leg_phase=0.65)

    # Render at 2x width/height? 540x1200 analytic is already super crisp; let's do 2x supersampling (1080x2400) for zero aliasing!
    rw, rh = args.width * 2, args.height * 2
    rgba_f = render_ellipsoids_pbr(rw, rh, view_mat, 60.0, opaque, shadows, textures, color_corr=(1.03, 0.96, 0.88))
    fg_img = Image.fromarray((np.clip(rgba_f, 0.0, 1.0) * 255.0).astype(np.uint8), mode="RGBA")
    fg_img = fg_img.resize((args.width, args.height), Image.Resampling.LANCZOS)

    comp = Image.alpha_composite(bg, fg_img)
    comp.convert("RGB").save(args.out, "PNG", optimize=True)

    # Also render a close-up inspection shot (spider at 0.72m) so user can inspect exact 3D model detail
    if args.closeup_out:
        view_close = mat4_rotate_x(18.0)
        opaque_c, shadows_c = build_spider_parts(0.0, -0.25, -0.78, -28.0, -0.355, leg_phase=0.65)
        rgba_c = render_ellipsoids_pbr(900, 900, view_close, 48.0, opaque_c, shadows_c, textures, color_corr=(1.03, 0.96, 0.88))
        bg_c = ImageOps.fit(Image.open(args.backdrop).convert("RGBA"), (900, 900),
                            method=Image.Resampling.LANCZOS, centering=(0.5, 0.65))
        fg_c = Image.fromarray((np.clip(rgba_c, 0.0, 1.0) * 255.0).astype(np.uint8), mode="RGBA")
        Image.alpha_composite(bg_c, fg_c).resize((600, 600), Image.Resampling.LANCZOS).convert("RGB").save(
            args.closeup_out, "PNG", optimize=True
        )

    dt = time.perf_counter() - t0
    print(f"RENDERED 3D PBR {args.out} ({args.width}x{args.height}) + closeup in {dt:.2f}s")


if __name__ == "__main__":
    main()
