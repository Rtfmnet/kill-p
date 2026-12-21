import argparse
import os
import time
from PIL import Image, ImageDraw, ImageFont, ImageOps


def load_font(size_px: int, bold: bool = True):
    candidates = [
        "C:/Windows/Fonts/Roboto-Bold.ttf" if bold else "C:/Windows/Fonts/Roboto-Regular.ttf",
        "C:/Windows/Fonts/segoeuib.ttf" if bold else "C:/Windows/Fonts/segoeui.ttf",
        "C:/Windows/Fonts/arialbd.ttf" if bold else "C:/Windows/Fonts/arial.ttf",
        "C:/Windows/Fonts/calibrib.ttf",
    ]
    for path in candidates:
        if os.path.exists(path):
            try:
                return ImageFont.truetype(path, max(10, int(round(size_px))))
            except Exception:
                pass
    return ImageFont.load_default()


def draw_centered_text(draw: ImageDraw.ImageDraw, text: str, cx: float, cy: float, font, color):
    bbox = draw.textbbox((0, 0), text, font=font)
    tw = bbox[2] - bbox[0]
    th = bbox[3] - bbox[1]
    draw.text((cx - tw / 2 - bbox[0], cy - th / 2 - bbox[1]), text, font=font, fill=color)


def load_camera_backdrop(w: int, h: int, backdrop_path: str | None) -> Image.Image:
    """Loads a real/photorealistic camera photo fitted to screen aspect ratio, or falls back to dark room gradient."""
    if backdrop_path and os.path.exists(backdrop_path):
        src = Image.open(backdrop_path).convert("RGBA")
        return ImageOps.fit(src, (w, h), method=Image.Resampling.LANCZOS, centering=(0.5, 0.5))

    # Fallback minimal dark gradient if no backdrop image is provided
    img = Image.new("RGBA", (w, h), (32, 30, 38, 255))
    draw = ImageDraw.Draw(img, "RGBA")
    for y in range(h):
        t = y / max(1, h)
        c = int(60 - t * 22)
        draw.line([(0, y), (w, y)], fill=(c, c - 3, c - 6, 255))
    return img


def draw_toggle_pill(draw, left, top, width, height, label, active, accent_rgb, w):
    s = w / 1080.0
    radius = height * 0.5
    bg = (28, 42, 68, 225) if active else (16, 14, 28, 160)
    border = (*accent_rgb, 255) if active else (255, 255, 255, 115)
    bw = max(1, int(round((5.0 if active else 2.5) * s)))
    box = [left, top, left + width, top + height]
    draw.rounded_rectangle(box, radius=radius, fill=bg, outline=border, width=bw)
    font = load_font(w * 0.034, bold=True)
    text_col = (*accent_rgb, 255) if active else (240, 240, 240, 220)
    draw_centered_text(draw, label, left + width / 2, top + height / 2, font, text_col)


def render_3d_start(base: Image.Image, entity: str, diff: str, title: str, subtitle: str) -> Image.Image:
    """Exact 1:1 Android Canvas overlay matching ArDemoOverlayView.drawStartMenu()."""
    w, h = base.size
    s = w / 1080.0
    ui = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    draw = ImageDraw.Draw(ui, "RGBA")

    top = h * 0.036
    top_btn_h = h * 0.048
    stroke_thin = max(1, int(round(3.0 * s)))
    stroke_banner = max(1, int(round(4.5 * s)))
    stroke_play = max(1, int(round(6.0 * s)))

    # Top-left: 2D fallback button
    r_2d = [w * 0.04, top, w * 0.30, top + top_btn_h]
    draw.rounded_rectangle(r_2d, radius=top_btn_h * 0.5, fill=(28, 16, 48, 185),
                           outline=(255, 212, 38, 255), width=stroke_thin)
    draw_centered_text(draw, "2D Гоблін", (r_2d[0] + r_2d[2]) / 2, (r_2d[1] + r_2d[3]) / 2,
                       load_font(w * 0.034), (255, 212, 38, 255))

    # Top-right: Exit app button (crisp vector X + text)
    r_ex = [w * 0.72, top, w * 0.96, top + top_btn_h]
    draw.rounded_rectangle(r_ex, radius=top_btn_h * 0.5, fill=(28, 16, 48, 185),
                           outline=(255, 112, 112, 255), width=stroke_thin)
    ex_cy = (r_ex[1] + r_ex[3]) / 2
    ex_x = r_ex[0] + w * 0.052
    xr = w * 0.0105
    xw = max(2, int(round(4.5 * s)))
    draw.line([(ex_x - xr, ex_cy - xr), (ex_x + xr, ex_cy + xr)], fill=(255, 255, 255, 255), width=xw)
    draw.line([(ex_x + xr, ex_cy - xr), (ex_x - xr, ex_cy + xr)], fill=(255, 255, 255, 255), width=xw)
    draw_centered_text(draw, "Вихід", (r_ex[0] + r_ex[2]) / 2 + w * 0.018, ex_cy,
                       load_font(w * 0.034), (255, 255, 255, 255))

    # Title banner
    title_y = h * 0.155
    r_title = [w * 0.08, title_y - h * 0.052, w * 0.92, title_y + h * 0.052]
    draw.rounded_rectangle(r_title, radius=34 * s, fill=(14, 20, 36, 190),
                           outline=(0, 229, 255, 255), width=stroke_banner)
    draw_centered_text(draw, title, w * 0.5, title_y - h * 0.013, load_font(w * 0.074), (128, 222, 234, 255))
    draw_centered_text(draw, subtitle, w * 0.5, title_y + h * 0.025, load_font(w * 0.030), (255, 255, 255, 255))

    # Row 1: Character selector ("Павук 3D" vs "Кібер-Око 3D")
    pad = w * 0.06
    gap = w * 0.025
    row_h = h * 0.058
    half_w = (w - pad * 2 - gap) * 0.5
    e_top = h * 0.575
    draw_toggle_pill(draw, pad, e_top, half_w, row_h, "Павук 3D", entity == "spider", (255, 82, 82), w)
    draw_toggle_pill(draw, pad + half_w + gap, e_top, half_w, row_h, "Кібер-Око 3D", entity == "drone", (0, 229, 255), w)

    # Row 2: Difficulty selector
    d_top = e_top + row_h + h * 0.018
    third_w = (w - pad * 2 - gap * 2) / 3.0
    diffs = [
        ("easy", "Легкий", (102, 238, 87)),
        ("medium", "Середній", (255, 202, 40)),
        ("hard", "Складний", (255, 82, 82)),
    ]
    for i, (key, label, col) in enumerate(diffs):
        draw_toggle_pill(draw, pad + i * (third_w + gap), d_top, third_w, row_h, label, diff == key, col, w)

    # Big green PLAY button
    bw, bh = w * 0.68, h * 0.092
    bx, by = (w - bw) * 0.5, h * 0.76
    draw.rounded_rectangle([bx, by, bx + bw, by + bh], radius=bh * 0.5,
                           fill=(67, 209, 71, 255), outline=(255, 255, 255, 255), width=stroke_play)
    pcy = by + bh * 0.5
    px = w * 0.345
    pr = w * 0.024
    draw.polygon([(px - pr * 0.7, pcy - pr), (px + pr, pcy), (px - pr * 0.7, pcy + pr)], fill=(255, 255, 255, 255))
    draw_centered_text(draw, "ГРАТИ", w * 0.545, pcy, load_font(w * 0.072), (255, 255, 255, 255))

    # Bottom hint (with subtle drop shadow for legibility over real hardwood floor)
    hint_y = by + bh + h * 0.042
    hint_font = load_font(w * 0.030)
    draw_centered_text(draw, "Поводьте телефоном по підлозі та столу", w * 0.5 + 2 * s, hint_y + 2 * s,
                       hint_font, (0, 0, 0, 160))
    draw_centered_text(draw, "Поводьте телефоном по підлозі та столу", w * 0.5, hint_y,
                       hint_font, (255, 255, 255, 235))

    return Image.alpha_composite(base, ui)


def main():
    t0 = time.perf_counter()
    parser = argparse.ArgumentParser(description="Fast Android AR UI Screen Preview Renderer")
    parser.add_argument("--screen", default="3d_start", choices=["3d_start"])
    parser.add_argument("--entity", default="spider", choices=["spider", "drone"])
    parser.add_argument("--diff", default="easy", choices=["easy", "medium", "hard"])
    parser.add_argument("--title", default="AR МИСЛИВЕЦЬ 3D")
    parser.add_argument("--subtitle", default="ARCore 6DoF • Двустволка • Укриття за столом")
    parser.add_argument(
        "--backdrop",
        default=".agents/skills/screen-preview/assets/room_backdrop.jpg",
        help="Path to photorealistic room camera photo",
    )
    parser.add_argument("--width", type=int, default=1080)
    parser.add_argument("--height", type=int, default=2400)
    parser.add_argument("--out-width", type=int, default=540, help="Final output width after supersampling")
    parser.add_argument("--out", default="ai-sandbox/preview.png")
    args = parser.parse_args()

    os.makedirs(os.path.dirname(os.path.abspath(args.out)), exist_ok=True)
    img = load_camera_backdrop(args.width, args.height, args.backdrop)
    img = render_3d_start(img, args.entity, args.diff, args.title, args.subtitle)

    if args.out_width and args.out_width < args.width:
        out_h = int(round(args.height * (args.out_width / args.width)))
        img = img.resize((args.out_width, out_h), Image.Resampling.LANCZOS)

    img.convert("RGB").save(args.out, "PNG", optimize=True)
    dt = time.perf_counter() - t0
    print(f"RENDERED {args.out} ({img.size[0]}x{img.size[1]}) in {dt:.2f}s")


if __name__ == "__main__":
    main()
