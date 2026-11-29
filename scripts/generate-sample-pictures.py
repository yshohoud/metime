#!/usr/bin/env python3
"""Paints the 24 debug sample pictures (feature 002 T004, research.md R12).

Original, generated artwork (no third-party images, so no licences to track): landscapes, seas,
cities at night, abstract shapes and close-ups, each with its own colours so the card colour engine
is exercised on varied pictures. Deterministic: the same seed gives the same files.

Needs Pillow (dev only, not an app dependency):
  python3 -m venv .venv && .venv/bin/pip install pillow==11.3.0
  .venv/bin/python scripts/generate-sample-pictures.py
Writes design/sample-pictures/p01.jpg … p24.jpg (640 x 360).
"""
import math
import pathlib
import random

from PIL import Image, ImageDraw, ImageFilter

ROOT = pathlib.Path(__file__).resolve().parent.parent
OUT = ROOT / "design" / "sample-pictures"
W, H = 640, 360

# (sky top, sky bottom, ground/accent, highlight) per picture; picked to span the colour wheel.
PALETTES = [
    ("#0b1d3a", "#f28c38", "#1d2b2f", "#ffd27a"),  # dusk mountains
    ("#87c5f0", "#e8f4fb", "#3f7d3a", "#f6e27f"),  # meadow
    ("#06283d", "#1363df", "#0a3d62", "#dff6ff"),  # sea
    ("#120c2c", "#3b1c5a", "#0d0d16", "#ffcc33"),  # city night
    ("#f7d9c4", "#f2a49a", "#8c3b4a", "#fff3e6"),  # pastel dunes
    ("#1b3022", "#5b8c5a", "#26412b", "#e3d985"),  # forest
    ("#ffcf56", "#ff6b35", "#7a2e1b", "#fff1c1"),  # desert sun
    ("#2e1f47", "#c06c84", "#355c7d", "#f8b195"),  # synth sunset
    ("#e0e7ee", "#b8c6d1", "#4a5a68", "#ffffff"),  # snow
    ("#003049", "#669bbc", "#c1121f", "#fdf0d5"),  # harbour
    ("#2b2d42", "#8d99ae", "#ef233c", "#edf2f4"),  # abstract red
    ("#264653", "#2a9d8f", "#e9c46a", "#f4a261"),  # abstract teal
    ("#3d0e61", "#9d4edd", "#240046", "#e0aaff"),  # violet waves
    ("#0f3d3e", "#e2dcc8", "#100f0f", "#f1f1f1"),  # ink and paper
    ("#ff9f1c", "#ffbf69", "#2ec4b6", "#cbf3f0"),  # beach
    ("#4a0e0e", "#b23a48", "#2b0a0a", "#fcb9b2"),  # wine
    ("#14213d", "#fca311", "#000000", "#e5e5e5"),  # gold night
    ("#606c38", "#dda15e", "#283618", "#fefae0"),  # autumn field
    ("#3a0ca3", "#4361ee", "#7209b7", "#4cc9f0"),  # neon
    ("#cdb4db", "#ffc8dd", "#a2d2ff", "#bde0fe"),  # soft blocks
    ("#1a1a2e", "#16213e", "#e94560", "#0f3460"),  # stage lights
    ("#e76f51", "#f4a261", "#264653", "#e9c46a"),  # terracotta
    ("#081c15", "#2d6a4f", "#95d5b2", "#d8f3dc"),  # jungle
    ("#5f0f40", "#9a031e", "#fb8b24", "#e36414"),  # ember
]


def rgb(hex_colour):
    return tuple(int(hex_colour[i:i + 2], 16) for i in (1, 3, 5))


def mix(a, b, t):
    return tuple(round(a[i] + (b[i] - a[i]) * t) for i in range(3))


def gradient(top, bottom):
    img = Image.new("RGB", (W, H))
    px = img.load()
    for y in range(H):
        c = mix(top, bottom, y / (H - 1))
        for x in range(W):
            px[x, y] = c
    return img


def ridge(draw, rnd, base_y, amplitude, colour):
    points = [(0, H)]
    y = base_y
    for x in range(0, W + 20, 20):
        y = max(H * 0.25, min(H, y + rnd.uniform(-amplitude, amplitude)))
        points.append((x, y))
    points.append((W, H))
    draw.polygon(points, fill=colour)


def landscape(img, rnd, pal):
    draw = ImageDraw.Draw(img)
    sun = rgb(pal[3])
    cx, cy, r = rnd.randint(120, 520), rnd.randint(60, 150), rnd.randint(28, 55)
    draw.ellipse((cx - r, cy - r, cx + r, cy + r), fill=sun)
    ground = rgb(pal[2])
    for i, depth in enumerate((0.55, 0.68, 0.8)):
        ridge(draw, rnd, H * depth, 14 + i * 4, mix(ground, rgb(pal[1]), 0.5 - i * 0.22))


def sea(img, rnd, pal):
    draw = ImageDraw.Draw(img)
    horizon = int(H * rnd.uniform(0.45, 0.6))
    water = rgb(pal[2])
    draw.rectangle((0, horizon, W, H), fill=water)
    light = rgb(pal[3])
    for _ in range(140):
        x, y = rnd.randint(0, W), rnd.randint(horizon, H)
        w = rnd.randint(10, 60)
        draw.line((x, y, x + w, y), fill=mix(water, light, rnd.uniform(0.3, 0.8)), width=2)


def city(img, rnd, pal):
    draw = ImageDraw.Draw(img)
    x = 0
    body, light = rgb(pal[2]), rgb(pal[3])
    while x < W:
        w, h = rnd.randint(30, 80), rnd.randint(80, 260)
        draw.rectangle((x, H - h, x + w, H), fill=body)
        for wy in range(H - h + 10, H - 10, 14):
            for wx in range(x + 6, x + w - 6, 12):
                if rnd.random() < 0.45:
                    draw.rectangle((wx, wy, wx + 5, wy + 7), fill=light)
        x += w + rnd.randint(2, 10)


def shapes(img, rnd, pal):
    draw = ImageDraw.Draw(img, "RGBA")
    colours = [rgb(c) for c in pal]
    for _ in range(18):
        c = rnd.choice(colours)
        x, y, s = rnd.randint(-60, W), rnd.randint(-60, H), rnd.randint(40, 200)
        if rnd.random() < 0.5:
            draw.ellipse((x, y, x + s, y + s), fill=c + (rnd.randint(120, 230),))
        else:
            draw.rectangle((x, y, x + s, y + s * 0.6), fill=c + (rnd.randint(120, 230),))


def waves(img, rnd, pal):
    draw = ImageDraw.Draw(img)
    colours = [rgb(c) for c in pal]
    for band in range(9):
        c = colours[band % len(colours)]
        phase, amp, base = rnd.uniform(0, 6), rnd.uniform(10, 40), H * (band + 1) / 10
        pts = [(x, base + amp * math.sin(x / 60 + phase)) for x in range(0, W + 10, 10)]
        draw.polygon(pts + [(W, H), (0, H)], fill=c)


SCENES = [landscape, sea, city, shapes, waves]


def main():
    OUT.mkdir(parents=True, exist_ok=True)
    for i, pal in enumerate(PALETTES):
        rnd = random.Random(1000 + i)
        img = gradient(rgb(pal[0]), rgb(pal[1]))
        SCENES[i % len(SCENES)](img, rnd, pal)
        img = img.filter(ImageFilter.GaussianBlur(0.6))
        name = f"p{i + 1:02d}.jpg"
        img.save(OUT / name, "JPEG", quality=82, optimize=True)
        print("wrote", name)


if __name__ == "__main__":
    main()
