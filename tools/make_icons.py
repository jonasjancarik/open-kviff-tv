"""Draws the Open KVIFF launcher icon and TV banner into app/src/main/res.

Rendered at 4x and scaled down. Needs Pillow: python3 tools/make_icons.py
"""
import math, os
from PIL import Image, ImageDraw, ImageFilter, ImageFont

RES = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "app", "src", "main", "res")
FONT = os.path.join(RES, "font", "archivo_expanded_bold.ttf")
NAVY_TOP = (22, 36, 62)
NAVY = (8, 17, 31)
ACCENT = (54, 105, 199)
SS = 4


def vgrad(w, h, top, bottom):
    g = Image.new("RGB", (1, h))
    for y in range(h):
        t = y / max(h - 1, 1)
        g.putpixel((0, y), tuple(int(top[i] + (bottom[i] - top[i]) * t) for i in range(3)))
    return g.resize((w, h))


def glow(size, center, radius, color, alpha):
    w, h = size
    layer = Image.new("RGBA", size, color + (0,))
    m = Image.new("L", size, 0)
    d = ImageDraw.Draw(m)
    cx, cy = center
    d.ellipse([cx - radius, cy - radius, cx + radius, cy + radius], fill=alpha)
    m = m.filter(ImageFilter.GaussianBlur(radius * 0.55))
    layer.putalpha(m)
    return layer


def rounded_triangle(d, cx, cy, r, corner, fill):
    """Play triangle pointing right, centred on its centroid, with rounded corners."""
    pts = [(cx + r * math.cos(a), cy + r * math.sin(a)) for a in (0, 2 * math.pi / 3, 4 * math.pi / 3)]
    # Shrink, fill, then grow with a round pen: gives evenly rounded corners.
    k = corner / r
    inner = [(cx + (x - cx) * (1 - 2 * k), cy + (y - cy) * (1 - 2 * k)) for x, y in pts]
    d.polygon(inner, fill=fill)
    w = int(corner * 2)
    for i in range(3):
        a, b = inner[i], inner[(i + 1) % 3]
        d.line([a, b], fill=fill, width=w)
        d.ellipse([a[0] - corner, a[1] - corner, a[0] + corner, a[1] + corner], fill=fill)


def mark(size):
    """The symbol: a white play triangle over a blue one, offset, like two frames of film."""
    S = size * SS
    img = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    r = S * 0.30
    off = S * 0.07
    # The triangle's centroid sits right of its bounding box centre; shift so the pair looks centred.
    cx, cy = S * 0.5 + r * 0.25 - off * 0.3, S * 0.5
    rounded_triangle(d, cx - off * 0.65, cy + off * 0.5, r, S * 0.06, ACCENT + (255,))
    rounded_triangle(d, cx + off * 0.35, cy - off * 0.25, r, S * 0.06, (255, 255, 255, 255))
    return img


def icon(px):
    S = px * SS
    bg = vgrad(S, S, NAVY_TOP, NAVY).convert("RGBA")
    bg.alpha_composite(glow((S, S), (S * 0.5, S * 0.42), S * 0.42, ACCENT, 150))
    m = mark(int(px * 0.78))
    bg.alpha_composite(m, (int((S - m.width) / 2), int((S - m.height) / 2)))
    mask = Image.new("L", (S, S), 0)
    ImageDraw.Draw(mask).rounded_rectangle([0, 0, S - 1, S - 1], radius=S * 0.22, fill=255)
    out = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    out.paste(bg, (0, 0), mask)
    return out.resize((px, px), Image.LANCZOS)


def banner(w, h):
    W, H = w * SS, h * SS
    bg = vgrad(W, H, NAVY_TOP, NAVY).convert("RGBA")
    small = ImageFont.truetype(FONT, int(H * 0.12))
    big = ImageFont.truetype(FONT, int(H * 0.215))
    d = ImageDraw.Draw(bg)
    tw = max(d.textlength("OPEN", font=small), d.textlength("KVIFF", font=big))
    mw = int(H * 0.74)
    gap = -H * 0.03
    x0 = (W - (mw + gap + tw)) / 2
    bg.alpha_composite(glow((W, H), (x0 + mw * 0.5, H * 0.5), H * 0.6, ACCENT, 150))
    m = mark(mw // SS)
    bg.alpha_composite(m, (int(x0), int((H - m.height) / 2)))
    d = ImageDraw.Draw(bg)
    tx = x0 + mw + gap
    asc_s = small.getbbox("OPEN")
    asc_b = big.getbbox("KVIFF")
    hs = asc_s[3] - asc_s[1]
    hb = asc_b[3] - asc_b[1]
    line_gap = H * 0.06
    top = (H - (hs + line_gap + hb)) / 2
    d.text((tx, top - asc_s[1]), "OPEN", font=small, fill=(193, 196, 201, 255))
    d.text((tx - H * 0.006, top + hs + line_gap - asc_b[1]), "KVIFF", font=big, fill=(255, 255, 255, 255))
    return bg.convert("RGB").resize((w, h), Image.LANCZOS)


for name, px in (("mdpi", 48), ("hdpi", 72), ("xhdpi", 96), ("xxhdpi", 144), ("xxxhdpi", 192)):
    os.makedirs(os.path.join(RES, f"mipmap-{name}"), exist_ok=True)
    icon(px).save(os.path.join(RES, f"mipmap-{name}", "ic_launcher.png"), optimize=True)
banner(320, 180).save(os.path.join(RES, "drawable-xhdpi", "banner.png"), optimize=True)
