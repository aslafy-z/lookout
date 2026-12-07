#!/usr/bin/env python3
"""Draws the README images of docs/assets out of the screenshots of docs/screenshots.

hero-<theme>.png   the logo, the tagline and three phones: a pod's page, Now, an Argo CD app
screens-<theme>.png three phones: Search, Machines, a cluster's page

Needs Pillow. Run from the repository root, after take.sh.
"""
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont, features

ROOT = Path(__file__).resolve().parents[2]
SHOTS = ROOT / "docs/screenshots"
ASSETS = ROOT / "docs/assets"
INTER = ROOT / "app/src/main/res/font/inter.ttf"

THEMES = {
    "light": dict(top="#F6F7F9", bottom="#E9EBEE", border="#CDD2D8", text="#16191C", muted="#4D545C",
                  frame="#16191C", bracket="#2B5CD6", square="#6B4FD8"),
    "dark": dict(top="#191C20", bottom="#131518", border="#2F353B", text="#ECEEF0", muted="#A3AAB3",
                 frame="#2A3036", bracket="#8AB4FF", square="#B69CFF"),
}
# Everything is drawn at twice the size and scaled down, which smooths every edge.
S = 2


def font(size, weight):
    f = ImageFont.truetype(str(INTER), size * S)
    # The axes of Inter: optical size (the display cut), then weight.
    f.set_variation_by_axes([32, weight])
    return f


def canvas(width, height, theme):
    """A rounded card with a vertical gradient and a hairline border, and its mask."""
    t = THEMES[theme]
    w, h = width * S, height * S
    gradient = Image.linear_gradient("L").resize((w, h))
    card = Image.composite(Image.new("RGB", (w, h), t["bottom"]), Image.new("RGB", (w, h), t["top"]), gradient).convert("RGBA")
    mask = Image.new("L", (w, h), 0)
    ImageDraw.Draw(mask).rounded_rectangle((0, 0, w - 1, h - 1), radius=36 * S, fill=255)
    return card, mask


def finish(card, mask, theme, name):
    w, h = card.size
    ImageDraw.Draw(card).rounded_rectangle((S // 2, S // 2, w - 1 - S // 2, h - 1 - S // 2), radius=36 * S, outline=THEMES[theme]["border"], width=2 * S)
    out = card.resize((w // S, h // S), Image.LANCZOS)
    # The screenshots go in at the final size, scaled once: sharper, and a smaller file.
    for shot, x, y, width, radius in SCREENS:
        screen = Image.open(SHOTS / f"{shot}-{theme}.png").convert("RGB")
        screen = screen.resize((width, round(width * screen.height / screen.width)), Image.LANCZOS)
        glass = Image.new("L", (screen.width * S, screen.height * S), 0)
        ImageDraw.Draw(glass).rounded_rectangle((0, 0, glass.width - 1, glass.height - 1), radius=radius * S, fill=255)
        out.paste(screen, (x, y), glass.resize(screen.size, Image.LANCZOS))
    SCREENS.clear()
    out.putalpha(mask.resize(out.size, Image.LANCZOS))
    # A palette of 256 colors when Pillow has libimagequant: a third of the size, no visible loss.
    if features.check("libimagequant"):
        out = out.quantize(256, method=Image.Quantize.LIBIMAGEQUANT, dither=Image.Dither.FLOYDSTEINBERG)
    out.save(ASSETS / f"{name}-{theme}.png", optimize=True)
    print(f"{name}-{theme}.png")


SCREENS = []


def phone(card, theme, shot, x, y, width):
    """A phone of that outer width at (x, y), showing the screenshot, 1080 by 2400 on the device."""
    bezel, radius = 12, 58
    height = round((width - 2 * bezel) * 2400 / 1080) + 2 * bezel
    ImageDraw.Draw(card).rounded_rectangle((x * S, y * S, (x + width) * S, (y + height) * S), radius=radius * S, fill=THEMES[theme]["frame"])
    SCREENS.append((shot, x + bezel, y + bezel, width - 2 * bezel, radius - bezel))


def logo(card, theme, x, y, size):
    """The mark of docs/assets/logo.svg, without its tile: a machine between two brackets."""
    t = THEMES[theme]
    d = ImageDraw.Draw(card)
    k = size * S / 28.5  # The brackets span 28.5 units of the drawing, from 21.75 to 50.25.
    at = lambda px, py: (x * S + (px - 21.75) * k, y * S + (py - 21.75) * k)
    stroke = round(4.6 * k)
    for points in ([(28.4, 21.75), (21.75, 21.75), (21.75, 50.25), (28.4, 50.25)], [(43.6, 21.75), (50.25, 21.75), (50.25, 50.25), (43.6, 50.25)]):
        d.line([at(*p) for p in points], fill=t["bracket"], width=stroke, joint="curve")
        for p in points:
            cx, cy = at(*p)
            d.ellipse((cx - stroke / 2, cy - stroke / 2, cx + stroke / 2, cy + stroke / 2), fill=t["bracket"])
    d.rounded_rectangle((*at(29.35, 29.35), *at(42.65, 42.65)), radius=3 * k, fill=t["square"])


def hero(theme):
    t = THEMES[theme]
    card, mask = canvas(1680, 1120, theme)
    d = ImageDraw.Draw(card)
    logo(card, theme, 100, 93, 46)
    d.text((168 * S, 92 * S), "Lookout", font=font(40, 600), fill=t["text"])
    d.text((97 * S, 172 * S), "Opens on what needs attention.", font=font(92, 650), fill=t["text"])
    d.text((99 * S, 296 * S), "A Kubernetes and Talos client for Android.", font=font(37, 400), fill=t["muted"])
    phone(card, theme, "object", 102, 502, 452)
    phone(card, theme, "argo", 1126, 502, 452)
    phone(card, theme, "now", 614, 430, 452)
    finish(card, mask, theme, "hero")


def screens(theme):
    card, mask = canvas(1680, 1100, theme)
    for i, shot in enumerate(("search", "machines", "cluster")):
        phone(card, theme, shot, 114 + i * 516, 86, 420)
    finish(card, mask, theme, "screens")


for theme in THEMES:
    hero(theme)
    screens(theme)
