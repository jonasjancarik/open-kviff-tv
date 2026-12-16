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
    """
    The symbol: a white play triangle over a blue one, offset down and left like an earlier frame.

    Placed by what is drawn, not by the triangles' geometry: the white triangle (what the eye
    follows) is centred vertically, and the pair is centred horizontally on its visual weight,
    nudged a little right as play symbols usually are.
    """
    S = size * SS
    r = S * 0.30
    corner = S * 0.06
    off = S * 0.07
    white = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    blue = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    rounded_triangle(ImageDraw.Draw(white), S / 2, S / 2, r, corner, (255, 255, 255, 255))
    rounded_triangle(ImageDraw.Draw(blue), S / 2 - off, S / 2 + off * 0.75, r, corner, ACCENT + (255,))
    pair = blue.copy()
    pair.alpha_composite(white)
    wb = white.split()[-1].getbbox()
    pb = pair.split()[-1].getbbox()
    # Horizontal: halfway between the pair's outline centre and its weight centre.
    mx = mass_x(pair.split()[-1])
    cx = ((pb[0] + pb[2]) / 2 + mx) / 2
    dx = S / 2 - cx
    dy = S / 2 - (wb[1] + wb[3]) / 2
    img = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    img.alpha_composite(pair, (int(round(dx)), int(round(dy))))
    return img


def mass_x(alpha):
    w, h = alpha.size
    small = alpha.resize((w // 8, h // 8))
    px = small.load()
    sx = tot = 0
    for y in range(small.height):
        for x in range(small.width):
            sx += x * px[x, y]
            tot += px[x, y]
    return (sx / tot + 0.5) * 8


def icon(px):
    S = px * SS
    bg = vgrad(S, S, NAVY_TOP, NAVY).convert("RGBA")
    bg.alpha_composite(glow((S, S), (S * 0.5, S * 0.47), S * 0.42, ACCENT, 150))
    m = mark(int(px * 0.78))
    bg.alpha_composite(m, (int((S - m.width) / 2), int((S - m.height) / 2)))
    mask = Image.new("L", (S, S), 0)
    ImageDraw.Draw(mask).rounded_rectangle([0, 0, S - 1, S - 1], radius=S * 0.22, fill=255)
    out = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    out.paste(bg, (0, 0), mask)
    return out.resize((px, px), Image.LANCZOS)


def banner(w, h):
    """Symbol and name as one group, centred on what is drawn (as other apps' banners are)."""
    W, H = w * SS, h * SS
    bg = vgrad(W, H, NAVY_TOP, NAVY).convert("RGBA")
    small = ImageFont.truetype(FONT, int(H * 0.12))
    big = ImageFont.truetype(FONT, int(H * 0.215))
    m = mark(int(h * 0.74))
    mb = m.split()[-1].getbbox()
    a = small.getbbox("OPEN")
    b = big.getbbox("KVIFF")
    hs, hb = a[3] - a[1], b[3] - b[1]
    line_gap = H * 0.06
    text_w = max(a[2] - a[0], b[2] - b[0])
    gap = H * 0.10
    group_w = (mb[2] - mb[0]) + gap + text_w
    left = (W - group_w) / 2
    mx = left - mb[0]
    bg.alpha_composite(glow((W, H), (mx + m.width * 0.5, H * 0.5), H * 0.6, ACCENT, 150))
    bg.alpha_composite(m, (int(mx), int((H - m.height) / 2)))
    d = ImageDraw.Draw(bg)
    tx = left + (mb[2] - mb[0]) + gap
    top = (H - (hs + line_gap + hb)) / 2
    d.text((tx - a[0], top - a[1]), "OPEN", font=small, fill=(193, 196, 201, 255))
    d.text((tx - b[0], top + hs + line_gap - b[1]), "KVIFF", font=big, fill=(255, 255, 255, 255))
    return bg.convert("RGB").resize((w, h), Image.LANCZOS)


for name, px in (("mdpi", 48), ("hdpi", 72), ("xhdpi", 96), ("xxhdpi", 144), ("xxxhdpi", 192)):
    os.makedirs(os.path.join(RES, f"mipmap-{name}"), exist_ok=True)
    icon(px).save(os.path.join(RES, f"mipmap-{name}", "ic_launcher.png"), optimize=True)
banner(320, 180).save(os.path.join(RES, "drawable-xhdpi", "banner.png"), optimize=True)
