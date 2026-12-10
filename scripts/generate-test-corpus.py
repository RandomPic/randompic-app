#!/usr/bin/env python3
"""Draws the test photo corpus of testdata/photos/ (issue #77).

Every image is drawn here, from a fixed seed: no photo of a real person and no third-party
image, so the corpus is free to use (see testdata/photos/LICENSES.md). The pictures are
stylised, not real photos: good enough to exercise import, filters, EXIF removal and the
category mapping, not to judge a classifier's real-world quality.

Usage:
    pip install pillow pillow-heif
    python3 scripts/generate-test-corpus.py [output-dir]

It rewrites the images, expected.json and LICENSES.md of the output directory
(testdata/photos/ by default). Run it again after changing the list below, and commit the
result: the tests read the committed files and never run this script.
"""

import datetime as dt
import io
import json
import math
import random
import sys
from pathlib import Path

from PIL import Image, ImageDraw, ImageEnhance, ImageFilter, ImageFont

try:
    import pillow_heif
except ImportError:  # pragma: no cover - the corpus has a HEIC file: the module is required.
    sys.exit("pillow-heif is missing: pip install pillow pillow-heif")

pillow_heif.register_heif_opener()

ROOT = Path(__file__).resolve().parent.parent
DEFAULT_OUT = ROOT / "testdata" / "photos"
GENERATOR = "scripts/generate-test-corpus.py"

WORDS = (
    "le la les un une des et pour avec dans sur par facture montant total date client adresse "
    "rendez-vous merci bonjour réunion projet semaine budget livraison commande référence page "
    "chapitre article prix quantité signature objet madame monsieur numéro contrat conditions "
    "paiement échéance service compte relevé ordonnance horaires menu entrée plat dessert"
).split()

SKIN = [(255, 224, 189), (241, 194, 125), (224, 172, 105), (198, 134, 66), (141, 85, 36), (92, 58, 33)]
HAIR = [(40, 30, 20), (90, 60, 30), (200, 160, 80), (20, 20, 20), (150, 80, 40), (120, 120, 120)]


def font(size):
    return ImageFont.load_default(size=size)


def sentence(rng, n):
    return " ".join(rng.choice(WORDS) for _ in range(n))


def noisy(img, rng, amount=10):
    """Adds sensor-like grain, so the JPEGs look less flat."""
    grain = Image.effect_noise(img.size, amount).convert("RGB")
    return Image.blend(img, grain, 0.06)


def gradient(size, top, bottom):
    w, h = size
    img = Image.new("RGB", size)
    d = ImageDraw.Draw(img)
    for y in range(h):
        t = y / max(1, h - 1)
        d.line([(0, y), (w, y)], fill=tuple(int(a + (b - a) * t) for a, b in zip(top, bottom)))
    return img


def paste_rotated(background, item, center, angle, shadow=True):
    rotated = item.convert("RGBA").rotate(angle, expand=True, resample=Image.BICUBIC)
    x = int(center[0] - rotated.width / 2)
    y = int(center[1] - rotated.height / 2)
    if shadow:
        mask = rotated.split()[3].filter(ImageFilter.GaussianBlur(12))
        dark = Image.new("RGBA", rotated.size, (0, 0, 0, 0))
        dark.putalpha(mask.point(lambda a: a * 0.5))
        background.paste(dark, (x + 14, y + 18), dark)
    background.paste(rotated, (x, y), rotated)


def table_background(rng, size):
    base = rng.choice([(150, 105, 70), (120, 85, 60), (200, 190, 175), (70, 70, 75), (180, 150, 110)])
    img = gradient(size, base, tuple(max(0, c - 40) for c in base))
    d = ImageDraw.Draw(img)
    for _ in range(60):  # wood grain or fabric texture
        y = rng.randrange(size[1])
        shade = tuple(max(0, c - rng.randrange(10, 30)) for c in base)
        d.line([(0, y), (size[0], y + rng.randrange(-30, 30))], fill=shade, width=rng.randrange(1, 4))
    return img


# Documents and paper ----------------------------------------------------------------------


def page(rng, kind):
    w, h = 620, 860
    img = Image.new("RGB", (w, h), (250, 250, 246))
    d = ImageDraw.Draw(img)
    y = 50
    d.text((50, y), sentence(rng, 3).capitalize(), font=font(34), fill=(20, 20, 20))
    y += 70
    if kind == "form":
        for _ in range(8):
            d.text((50, y), sentence(rng, 2).capitalize() + " :", font=font(18), fill=(30, 30, 30))
            d.rectangle([250, y - 4, w - 50, y + 26], outline=(60, 60, 60), width=2)
            y += 60
    elif kind == "table":
        cols = 4
        for r in range(12):
            for c in range(cols):
                x0 = 50 + c * (w - 100) // cols
                x1 = 50 + (c + 1) * (w - 100) // cols
                d.rectangle([x0, y, x1, y + 40], outline=(80, 80, 80))
                text = sentence(rng, 1) if c == 0 or r == 0 else f"{rng.randrange(1, 999)},{rng.randrange(10, 99)}"
                d.text((x0 + 8, y + 10), text, font=font(16), fill=(20, 20, 20))
            y += 40
    elif kind == "book":
        col = (w - 130) // 2
        for c in range(2):
            yy = y
            while yy < h - 70:
                d.line([(50 + c * (col + 30), yy), (50 + c * (col + 30) + rng.randrange(col - 60, col), yy)],
                       fill=(60, 60, 60), width=6)
                yy += 20
        d.text((w // 2 - 10, h - 45), str(rng.randrange(2, 400)), font=font(16), fill=(60, 60, 60))
    elif kind == "handwritten":
        img.paste((252, 248, 220), (0, 0, w, h))
        for yy in range(y, h - 40, 34):
            d.line([(30, yy + 26), (w - 30, yy + 26)], fill=(170, 200, 230), width=1)
            x = 50
            while x < w - 80 and rng.random() < 0.97:
                seg = rng.randrange(20, 70)
                pts = [(x + i, yy + 12 + 6 * math.sin((x + i) / rng.uniform(3, 6))) for i in range(0, seg, 2)]
                d.line(pts, fill=(30, 50, 140), width=2)
                x += seg + rng.randrange(8, 18)
    else:  # letter
        while y < h - 120:
            d.text((50, y), sentence(rng, 8), font=font(17), fill=(25, 25, 25))
            y += 28
            if rng.random() < 0.15:
                y += 20
        d.text((w - 220, h - 90), sentence(rng, 2), font=font(18), fill=(25, 25, 25))
    return img


def document(rng, kind):
    bg = table_background(rng, (1024, 1280))
    paste_rotated(bg, page(rng, kind), (512 + rng.randrange(-40, 40), 640 + rng.randrange(-40, 40)),
                  rng.uniform(-9, 9))
    return noisy(bg, rng).filter(ImageFilter.GaussianBlur(0.6))


def receipt(rng, _kind):
    w = 300
    lines = rng.randrange(12, 22)
    h = 160 + lines * 26 + 120
    paper = Image.new("RGB", (w, h), (248, 248, 244))
    d = ImageDraw.Draw(paper)
    d.text((70, 30), sentence(rng, 2).upper(), font=font(22), fill=(20, 20, 20))
    d.text((60, 70), f"{rng.randrange(1, 99)} rue {rng.choice(WORDS)}", font=font(14), fill=(40, 40, 40))
    y = 120
    total = 0
    for _ in range(lines):
        price = rng.randrange(50, 2500) / 100
        total += price
        d.text((20, y), rng.choice(WORDS).upper(), font=font(15), fill=(30, 30, 30))
        d.text((w - 90, y), f"{price:6.2f}", font=font(15), fill=(30, 30, 30))
        y += 26
    d.line([(20, y + 8), (w - 20, y + 8)], fill=(30, 30, 30), width=2)
    d.text((20, y + 20), "TOTAL EUR", font=font(20), fill=(10, 10, 10))
    d.text((w - 110, y + 20), f"{total:7.2f}", font=font(20), fill=(10, 10, 10))
    for x in range(40, w - 40, 6):  # barcode
        if rng.random() < 0.6:
            d.line([(x, h - 60), (x, h - 20)], fill=(0, 0, 0), width=rng.choice([1, 2, 3]))
    bg = table_background(rng, (960, 1280))
    paste_rotated(bg, paper, (480, 640), rng.uniform(-12, 12))
    return noisy(bg, rng)


def whiteboard(rng, _kind):
    wall = gradient((1280, 960), (205, 200, 190), (170, 165, 155))
    board = Image.new("RGB", (1040, 700), (246, 247, 248))
    d = ImageDraw.Draw(board)
    d.rectangle([0, 0, 1039, 699], outline=(150, 150, 155), width=14)
    markers = [(20, 60, 170), (190, 30, 30), (20, 120, 50), (30, 30, 30)]
    for _ in range(rng.randrange(4, 8)):
        colour = rng.choice(markers)
        x, y = rng.randrange(60, 800), rng.randrange(60, 560)
        shape = rng.choice(["box", "arrow", "words", "curve"])
        if shape == "box":
            d.rectangle([x, y, x + rng.randrange(100, 220), y + rng.randrange(60, 120)], outline=colour, width=5)
        elif shape == "arrow":
            x2, y2 = x + rng.randrange(-200, 200), y + rng.randrange(-150, 150)
            d.line([(x, y), (x2, y2)], fill=colour, width=5)
            d.polygon([(x2, y2), (x2 - 16, y2 - 8), (x2 - 8, y2 - 16)], fill=colour)
        elif shape == "words":
            d.text((x, y), sentence(rng, 3), font=font(rng.randrange(28, 44)), fill=colour)
        else:
            pts = [(x + i * 12, y + 30 * math.sin(i / 2.5)) for i in range(20)]
            d.line(pts, fill=colour, width=5)
    for _ in range(3):  # ghosts of erased marker
        x, y = rng.randrange(60, 900), rng.randrange(60, 600)
        d.text((x, y), sentence(rng, 2), font=font(36), fill=(225, 228, 232))
    paste_rotated(wall, board, (640 + rng.randrange(-30, 30), 470), rng.uniform(-4, 4))
    return noisy(wall, rng)


def painting(rng, _kind):
    wall = gradient((960, 1200), rng.choice([(180, 60, 50), (60, 80, 110), (230, 225, 215)]), (90, 80, 75))
    canvas = Image.new("RGB", (560, 720), (0, 0, 0))
    d = ImageDraw.Draw(canvas)
    sky = gradient((560, 720), tuple(rng.randrange(60, 255) for _ in range(3)),
                   tuple(rng.randrange(0, 200) for _ in range(3)))
    canvas.paste(sky)
    for _ in range(140):  # brush strokes
        x, y = rng.randrange(560), rng.randrange(720)
        colour = tuple(min(255, max(0, c + rng.randrange(-60, 60))) for c in sky.getpixel((x, y)))
        d.ellipse([x, y, x + rng.randrange(20, 90), y + rng.randrange(8, 30)], fill=colour)
    framed = Image.new("RGB", (620, 780), (150, 115, 40))
    ImageDraw.Draw(framed).rectangle([0, 0, 619, 779], outline=(110, 80, 20), width=10)
    framed.paste(canvas, (30, 30))
    paste_rotated(wall, framed, (480, 560), rng.uniform(-2, 2))
    return noisy(wall, rng)


# Screens -----------------------------------------------------------------------------------


def screenshot(rng, kind):
    w, h = 720, 1560
    dark = rng.random() < 0.3
    bg, fg = ((18, 18, 22), (235, 235, 240)) if dark else ((255, 255, 255), (25, 25, 30))
    img = Image.new("RGB", (w, h), bg)
    d = ImageDraw.Draw(img)
    d.text((28, 14), f"{rng.randrange(7, 23)}:{rng.randrange(10, 59)}", font=font(26), fill=fg)
    d.rectangle([w - 90, 20, w - 40, 40], outline=fg, width=2)
    d.rectangle([w - 88, 22, w - 88 + rng.randrange(10, 46), 38], fill=fg)
    accent = rng.choice([(26, 115, 232), (0, 150, 136), (233, 30, 99), (255, 152, 0)])
    d.rectangle([0, 60, w, 170], fill=accent)
    d.text((40, 95), sentence(rng, 2).capitalize(), font=font(40), fill=(255, 255, 255))
    y = 200
    if kind == "chat":
        while y < h - 200:
            mine = rng.random() < 0.5
            bw = rng.randrange(220, 520)
            bh = rng.choice([70, 110])
            x0 = w - bw - 30 if mine else 30
            d.rounded_rectangle([x0, y, x0 + bw, y + bh], 24, fill=accent if mine else (232, 232, 236))
            d.text((x0 + 22, y + 22), sentence(rng, 4), font=font(24),
                   fill=(255, 255, 255) if mine else (25, 25, 30))
            y += bh + 26
        d.rounded_rectangle([20, h - 140, w - 20, h - 60], 40, outline=fg, width=2)
    elif kind == "list":
        while y < h - 120:
            d.ellipse([30, y, 120, y + 90], fill=tuple(rng.randrange(80, 230) for _ in range(3)))
            d.text((150, y + 10), sentence(rng, 3).capitalize(), font=font(30), fill=fg)
            d.text((150, y + 52), sentence(rng, 5), font=font(22), fill=(130, 130, 140))
            d.line([(150, y + 112), (w, y + 112)], fill=(210, 210, 215))
            y += 130
    elif kind == "web":
        d.rectangle([30, y, w - 30, y + 360], fill=tuple(rng.randrange(100, 220) for _ in range(3)))
        y += 400
        d.text((30, y), sentence(rng, 4).capitalize(), font=font(42), fill=fg)
        y += 80
        while y < h - 80:
            d.text((30, y), sentence(rng, 6), font=font(26), fill=fg)
            y += 42
    else:  # settings
        while y < h - 120:
            d.text((40, y + 30), sentence(rng, 2).capitalize(), font=font(30), fill=fg)
            on = rng.random() < 0.5
            d.rounded_rectangle([w - 150, y + 25, w - 50, y + 75], 25, fill=accent if on else (190, 190, 195))
            cx = w - 75 if on else w - 125
            d.ellipse([cx - 22, y + 28, cx + 22, y + 72], fill=(255, 255, 255))
            d.line([(40, y + 110), (w - 40, y + 110)], fill=(215, 215, 220))
            y += 120
    d.rounded_rectangle([w // 2 - 120, h - 30, w // 2 + 120, h - 20], 5, fill=fg)
    return img


# People (drawn, never real) -----------------------------------------------------------------


def face(d, rng, cx, cy, r):
    skin, hair = rng.choice(SKIN), rng.choice(HAIR)
    d.ellipse([cx - r * 1.15, cy - r * 1.35, cx + r * 1.15, cy + r * 0.6], fill=hair)
    d.rectangle([cx - r * 0.45, cy + r * 0.9, cx + r * 0.45, cy + r * 1.6], fill=skin)
    d.ellipse([cx - r, cy - r * 1.2, cx + r, cy + r * 1.2], fill=skin)
    d.chord([cx - r * 1.05, cy - r * 1.35, cx + r * 1.05, cy - r * 0.1], 180, 360, fill=hair)
    for side in (-1, 1):
        ex = cx + side * r * 0.38
        d.ellipse([ex - r * 0.16, cy - r * 0.22, ex + r * 0.16, cy - r * 0.02], fill=(255, 255, 255))
        d.ellipse([ex - r * 0.08, cy - r * 0.18, ex + r * 0.08, cy - r * 0.04], fill=(40, 30, 25))
        d.arc([ex - r * 0.2, cy - r * 0.45, ex + r * 0.2, cy - r * 0.25], 200, 340, fill=hair, width=4)
    d.line([(cx, cy - r * 0.05), (cx - r * 0.08, cy + r * 0.3), (cx + r * 0.05, cy + r * 0.32)],
           fill=tuple(c - 30 for c in skin), width=3)
    d.arc([cx - r * 0.4, cy + r * 0.25, cx + r * 0.4, cy + r * 0.7], 20, 160, fill=(150, 50, 60), width=5)
    shirt = tuple(rng.randrange(30, 230) for _ in range(3))
    d.rounded_rectangle([cx - r * 1.9, cy + r * 1.5, cx + r * 1.9, cy + r * 4], int(r * 0.8), fill=shirt)


def portrait(rng, kind):
    w, h = (960, 1280)
    bg = gradient((w, h), tuple(rng.randrange(80, 240) for _ in range(3)), tuple(rng.randrange(20, 160) for _ in range(3)))
    d = ImageDraw.Draw(bg)
    for _ in range(25):
        x, y = rng.randrange(w), rng.randrange(h)
        d.ellipse([x, y, x + rng.randrange(60, 260), y + rng.randrange(60, 260)],
                  fill=tuple(rng.randrange(40, 255) for _ in range(3)))
    bg = bg.filter(ImageFilter.GaussianBlur(28))  # shallow depth of field
    d = ImageDraw.Draw(bg)
    if kind == "group":
        for i, cx in enumerate((240, 480, 720)):
            face(d, rng, cx + rng.randrange(-20, 20), 560 + (40 if i == 1 else 0) + rng.randrange(-30, 30), 115)
    else:
        face(d, rng, w // 2 + rng.randrange(-60, 60), 560, 230 if kind == "selfie" else 190)
    return noisy(bg, rng)


# Outdoors, food, animals, things --------------------------------------------------------------


def ridge(rng, w, base, amplitude):
    pts, n = [], 64
    phase = [rng.uniform(0, 6.28) for _ in range(3)]
    for i in range(n + 1):
        x = i * w / n
        y = base - amplitude * (0.6 * math.sin(x / 210 + phase[0]) + 0.3 * math.sin(x / 90 + phase[1])
                                + 0.1 * math.sin(x / 31 + phase[2]))
        pts.append((x, y))
    return pts


def landscape(rng, kind):
    w, h = 1280, 960
    if kind == "night":
        img = gradient((w, h), (8, 10, 30), (30, 30, 60))
        d = ImageDraw.Draw(img)
        for _ in range(150):
            x, y = rng.randrange(w), rng.randrange(h // 2)
            d.point((x, y), fill=(255, 255, 230))
        x = 0
        while x < w:
            bw, bh = rng.randrange(50, 130), rng.randrange(150, 520)
            d.rectangle([x, h - bh, x + bw, h], fill=(20, 20, 28))
            for wy in range(h - bh + 15, h - 20, 28):
                for wx in range(x + 8, x + bw - 12, 22):
                    if rng.random() < 0.35:
                        d.rectangle([wx, wy, wx + 10, wy + 14], fill=(255, 210, 120))
            x += bw + rng.randrange(2, 12)
        return noisy(img, rng, 20)
    sky_top = (70, 130, 210) if kind != "sunset" else (60, 40, 110)
    sky_bottom = (190, 220, 245) if kind != "sunset" else (250, 150, 80)
    img = gradient((w, h), sky_top, sky_bottom)
    d = ImageDraw.Draw(img)
    sun = (rng.randrange(150, w - 150), rng.randrange(80, 300))
    d.ellipse([sun[0] - 60, sun[1] - 60, sun[0] + 60, sun[1] + 60],
              fill=(255, 245, 200) if kind != "sunset" else (255, 190, 90))
    for _ in range(rng.randrange(2, 6)):
        cx, cy = rng.randrange(w), rng.randrange(60, 320)
        for k in range(5):
            d.ellipse([cx + k * 40 - 70, cy - 30 + (k % 2) * 15, cx + k * 40 + 50, cy + 40], fill=(250, 250, 252))
    if kind == "beach":
        d.rectangle([0, 520, w, 700], fill=(40, 110, 170))
        d.polygon([(0, 700)] + ridge(rng, w, 700, 20) + [(w, h), (0, h)], fill=(230, 210, 160))
        for x in range(0, w, 40):
            d.arc([x, 690, x + 60, 720], 180, 360, fill=(250, 250, 250), width=3)
    else:
        layers = [((120, 130, 160), 520, 180), ((80, 110, 90), 620, 120), ((50, 90, 50), 760, 60)]
        if kind == "field":
            layers = [((110, 160, 80), 640, 40), ((150, 180, 60), 760, 25)]
        for colour, base, amplitude in layers:
            d.polygon([(0, h)] + ridge(rng, w, base, amplitude) + [(w, h)], fill=colour)
        if kind == "mountain":
            for x0 in range(0, w, 90):
                d.polygon([(x0, 500), (x0 + 45, 430 + rng.randrange(-30, 30)), (x0 + 90, 500)], fill=(245, 245, 250))
        if kind in ("lake", "mountain"):
            d.rectangle([0, 800, w, h], fill=(60, 110, 160))
        for _ in range(rng.randrange(5, 14)):
            tx, ty = rng.randrange(w), rng.randrange(700, 880)
            d.rectangle([tx - 5, ty, tx + 5, ty + 40], fill=(80, 55, 30))
            d.polygon([(tx - 30, ty + 10), (tx, ty - 70), (tx + 30, ty + 10)], fill=(30, 80, 40))
    return noisy(img, rng)


def food(rng, kind):
    w, h = 1200, 1200
    img = table_background(rng, (w, h))
    d = ImageDraw.Draw(img)
    d.ellipse([150, 150, 1050, 1050], fill=(245, 245, 245), outline=(210, 210, 210), width=8)
    d.ellipse([250, 250, 950, 950], fill=(250, 250, 250))
    if kind == "pizza":
        d.ellipse([260, 260, 940, 940], fill=(210, 150, 70))
        d.ellipse([300, 300, 900, 900], fill=(200, 60, 40))
        for _ in range(40):
            x, y = rng.randrange(340, 840), rng.randrange(340, 840)
            if (x - 600) ** 2 + (y - 600) ** 2 < 250 ** 2:
                d.ellipse([x, y, x + 50, y + 50], fill=rng.choice([(250, 240, 200), (150, 30, 30), (40, 120, 40)]))
    elif kind == "salad":
        for _ in range(160):
            x, y = rng.randrange(300, 860), rng.randrange(300, 860)
            if (x - 600) ** 2 + (y - 600) ** 2 < 300 ** 2:
                d.ellipse([x, y, x + rng.randrange(30, 80), y + rng.randrange(20, 50)],
                          fill=rng.choice([(60, 150, 50), (100, 180, 60), (220, 40, 40), (250, 200, 40)]))
    elif kind == "pasta":
        for _ in range(90):
            pts = [(rng.randrange(330, 870), rng.randrange(330, 870))]
            for _ in range(6):
                x, y = pts[-1]
                pts.append((x + rng.randrange(-60, 60), y + rng.randrange(-60, 60)))
            d.line(pts, fill=(240, 210, 120), width=10)
        for _ in range(12):
            x, y = rng.randrange(450, 750), rng.randrange(450, 750)
            d.ellipse([x, y, x + 60, y + 60], fill=(170, 40, 30))
    else:  # cake
        d.rectangle([400, 450, 800, 750], fill=(120, 70, 40))
        d.rectangle([400, 420, 800, 470], fill=(250, 240, 245))
        for x in range(420, 800, 60):
            d.ellipse([x, 380, x + 40, 420], fill=(200, 20, 50))
    d.ellipse([1000, 80, 1180, 260], fill=(200, 225, 235), outline=(170, 190, 200), width=6)
    return noisy(img, rng)


def animal(rng, kind):
    w, h = 1280, 960
    img = gradient((w, h), (150, 200, 240), (90, 170, 80)) if kind != "cat" else table_background(rng, (w, h))
    d = ImageDraw.Draw(img)
    fur = rng.choice([(230, 140, 50), (60, 60, 60), (240, 235, 225), (140, 100, 60), (200, 200, 205)])
    if kind == "bird":
        d.line([(200, 650), (1100, 600)], fill=(90, 60, 30), width=24)
        d.ellipse([520, 420, 780, 620], fill=fur)
        d.ellipse([720, 380, 860, 500], fill=fur)
        d.polygon([(850, 440), (920, 455), (850, 470)], fill=(240, 180, 30))
        d.ellipse([790, 415, 810, 435], fill=(10, 10, 10))
        d.polygon([(530, 500), (380, 560), (540, 580)], fill=tuple(c - 40 for c in fur))
    else:
        cx, cy = 640, 520
        d.ellipse([cx - 300, cy - 50, cx + 200, cy + 260], fill=fur)  # body
        for lx in (cx - 240, cx - 140, cx + 40, cx + 130):
            d.rounded_rectangle([lx, cy + 180, lx + 60, cy + 360], 25, fill=fur)
        d.line([(cx - 290, cy + 60), (cx - 420, cy - 60)], fill=fur, width=36)  # tail
        d.ellipse([cx + 90, cy - 230, cx + 370, cy + 30], fill=fur)  # head
        if kind == "cat":
            d.polygon([(cx + 110, cy - 160), (cx + 140, cy - 300), (cx + 200, cy - 200)], fill=fur)
            d.polygon([(cx + 260, cy - 200), (cx + 320, cy - 300), (cx + 350, cy - 160)], fill=fur)
        else:
            d.ellipse([cx + 60, cy - 200, cx + 140, cy - 40], fill=tuple(max(0, c - 50) for c in fur))
            d.ellipse([cx + 320, cy - 200, cx + 400, cy - 40], fill=tuple(max(0, c - 50) for c in fur))
            d.ellipse([cx + 290, cy - 80, cx + 400, cy + 20], fill=tuple(min(255, c + 20) for c in fur))
        for ex in (cx + 170, cx + 270):
            d.ellipse([ex, cy - 140, ex + 40, cy - 95], fill=(40, 120, 40) if kind == "cat" else (40, 25, 10))
        d.polygon([(cx + 215, cy - 60), (cx + 245, cy - 60), (cx + 230, cy - 40)], fill=(60, 30, 30))
    return noisy(img, rng)


def thing(rng, kind):
    w, h = 1024, 1024
    if kind == "building":
        img = gradient((w, h), (120, 170, 230), (200, 225, 245))
        d = ImageDraw.Draw(img)
        d.rectangle([150, 200, 870, h], fill=rng.choice([(220, 200, 170), (190, 120, 90), (230, 230, 225)]))
        for y in range(250, h - 100, 120):
            for x in range(200, 820, 110):
                d.rectangle([x, y, x + 60, y + 80], fill=(80, 110, 140))
                d.rectangle([x - 6, y + 80, x + 66, y + 90], fill=(240, 240, 240))
        d.rectangle([450, h - 180, 570, h], fill=(90, 60, 40))
    elif kind == "flowers":
        img = gradient((w, h), (60, 120, 50), (30, 70, 30))
        d = ImageDraw.Draw(img)
        for _ in range(28):
            x, y = rng.randrange(60, w - 60), rng.randrange(60, h - 60)
            petal = rng.choice([(230, 60, 90), (250, 200, 40), (240, 240, 250), (180, 90, 200)])
            for a in range(0, 360, 60):
                px, py = x + 30 * math.cos(math.radians(a)), y + 30 * math.sin(math.radians(a))
                d.ellipse([px - 22, py - 22, px + 22, py + 22], fill=petal)
            d.ellipse([x - 14, y - 14, x + 14, y + 14], fill=(250, 180, 20))
    else:  # mug on a table
        img = table_background(rng, (w, h))
        d = ImageDraw.Draw(img)
        colour = tuple(rng.randrange(40, 240) for _ in range(3))
        d.rounded_rectangle([340, 360, 640, 720], 30, fill=colour)
        d.ellipse([340, 330, 640, 400], fill=tuple(min(255, c + 30) for c in colour))
        d.ellipse([370, 345, 610, 390], fill=(70, 40, 20))
        d.arc([590, 430, 740, 620], 270, 90, fill=colour, width=30)
    return noisy(img, rng)


def blurry(rng, kind):
    base = portrait(rng, "portrait") if kind == "portrait" else landscape(rng, "lake")
    return base.filter(ImageFilter.GaussianBlur(rng.uniform(9, 16)))


def dark(rng, kind):
    base = food(rng, "pasta") if kind == "food" else portrait(rng, "group") if kind == "group" else landscape(rng, "field")
    return noisy(ImageEnhance.Brightness(base).enhance(rng.uniform(0.08, 0.16)), rng, 30)


DRAWERS = {
    "document": document, "receipt": receipt, "whiteboard": whiteboard, "painting": painting,
    "screenshot": screenshot, "portrait": portrait, "group": portrait, "landscape": landscape,
    "food": food, "animal": animal, "object": thing, "blurry": blurry, "dark": dark,
}

# (category, variant, album, format, exif, gps), in a fixed order: the seed of an image is its index.
PLAN = (
    [("document", k, "Camera", "jpeg", True, False) for k in ("letter", "form", "table", "book", "handwritten")]
    + [("document", k, "Documents", "jpeg", True, False) for k in ("letter", "form", "table")]
    + [("document", k, "WhatsApp Images", "jpeg", False, False) for k in ("letter", "handwritten")]
    + [("receipt", None, "Camera", "jpeg", True, False)] * 3
    + [("receipt", None, "WhatsApp Images", "jpeg", False, False)]
    + [("whiteboard", None, "Camera", "jpeg", True, False)] * 5
    + [("whiteboard", None, "WhatsApp Images", "jpeg", False, False)]
    + [("painting", None, "Camera", "jpeg", True, False)] * 3
    + [("painting", None, "Download", "jpeg", False, False)]
    + [("screenshot", k, "Screenshots", "png", False, False) for k in ("chat", "list", "web", "settings") * 2]
    + [("screenshot", k, "Screenshots", "jpeg", False, False) for k in ("chat", "web")]
    + [("screenshot", "list", "WhatsApp Images", "jpeg", False, False)]
    + [("portrait", "selfie", "Camera", "jpeg", True, False)] * 4
    + [("portrait", "portrait", "Camera", "jpeg", True, False)] * 3
    + [("portrait", "selfie", "Camera", "heic", True, False)]
    + [("portrait", "portrait", "WhatsApp Images", "jpeg", False, False)]
    + [("group", "group", "Camera", "jpeg", True, False)] * 3
    + [("group", "group", "WhatsApp Images", "jpeg", False, False)]
    + [("landscape", k, "Camera", "jpeg", True, False) for k in ("mountain", "lake", "beach", "field", "sunset", "night")]
    + [("landscape", "mountain", "Camera", "jpeg", True, True), ("landscape", "beach", "Camera", "jpeg", True, True)]
    + [("landscape", "lake", "Camera", "heic", True, True)]
    + [("landscape", "field", "Vacances", "jpeg", True, False), ("landscape", "sunset", "Vacances", "jpeg", True, False)]
    + [("food", k, "Camera", "jpeg", True, False) for k in ("pizza", "salad", "pasta", "cake", "pizza")]
    + [("food", "cake", "WhatsApp Images", "jpeg", False, False)]
    + [("animal", k, "Camera", "jpeg", True, False) for k in ("cat", "dog", "bird", "cat", "dog")]
    + [("animal", "bird", "Vacances", "jpeg", True, False)]
    + [("object", k, "Camera", "jpeg", True, False) for k in ("mug", "building", "flowers")]
    + [("object", "flowers", "Camera", "png", False, False)]
    + [("blurry", k, "Camera", "jpeg", True, False) for k in ("portrait", "landscape", "portrait", "landscape")]
    + [("dark", k, "Camera", "jpeg", True, False) for k in ("food", "group", "field", "group")]
)

# Real places, for the EXIF GPS tags: they only need to be valid coordinates.
GPS_PLACES = [(45.8326, 6.8652), (43.2965, 5.3698), (48.8584, 2.2945)]

EXTENSIONS = {"jpeg": "jpg", "png": "png", "heic": "heic"}


def taken_at(rng):
    start = dt.datetime(2022, 1, 1, tzinfo=dt.timezone.utc)
    seconds = rng.randrange(int((dt.datetime(2026, 11, 30, tzinfo=dt.timezone.utc) - start).total_seconds()))
    return (start + dt.timedelta(seconds=seconds)).replace(microsecond=0)


def dms(value):
    value = abs(value)
    degrees = int(value)
    minutes = int((value - degrees) * 60)
    seconds = round(((value - degrees) * 60 - minutes) * 60 * 100)
    return ((degrees, 1), (minutes, 1), (seconds, 100))


def exif_for(when, gps_place):
    exif = Image.Exif()
    exif[0x010F] = "RandomPic"  # Make
    exif[0x0110] = "Test corpus"  # Model
    stamp = when.strftime("%Y:%m:%d %H:%M:%S")
    exif[0x0132] = stamp  # DateTime
    sub = exif.get_ifd(0x8769)
    sub[0x9003] = stamp  # DateTimeOriginal
    sub[0x9004] = stamp  # DateTimeDigitized
    sub[0x9011] = "+00:00"  # OffsetTimeOriginal
    if gps_place:
        lat, lon = gps_place
        gps = exif.get_ifd(0x8825)
        gps[1] = "N" if lat >= 0 else "S"
        gps[2] = tuple(a / b for a, b in dms(lat))
        gps[3] = "E" if lon >= 0 else "W"
        gps[4] = tuple(a / b for a, b in dms(lon))
    return exif


def main():
    out = Path(sys.argv[1]) if len(sys.argv) > 1 else DEFAULT_OUT
    out.mkdir(parents=True, exist_ok=True)
    for old in out.iterdir():
        if old.suffix.lower() in (".jpg", ".png", ".heic"):
            old.unlink()
    counters, entries, gps_index = {}, [], 0
    for index, (category, variant, album, fmt, has_exif, has_gps) in enumerate(PLAN):
        rng = random.Random(77_000 + index)
        img = DRAWERS[category](rng, variant).convert("RGB")
        counters[category] = counters.get(category, 0) + 1
        name = f"{category}-{counters[category]:02d}.{EXTENSIONS[fmt]}"
        when = taken_at(rng)
        place = None
        if has_gps:
            place = GPS_PLACES[gps_index % len(GPS_PLACES)]
            gps_index += 1
        kwargs = {}
        if has_exif:
            kwargs["exif"] = exif_for(when, place).tobytes()
        if fmt == "jpeg":
            img.save(out / name, "JPEG", quality=80, optimize=True, **kwargs)
        elif fmt == "png":
            img.save(out / name, "PNG", optimize=True, **kwargs)
        else:
            img.save(out / name, "HEIF", quality=60, **kwargs)
        entries.append({
            "file": name,
            "category": category,
            "variant": variant,
            "album": album,
            "takenAt": when.strftime("%Y-%m-%dT%H:%M:%SZ"),
            "exif": has_exif,
            "gps": has_gps,
        })
    manifest = {
        "description": "Expected facts of each test photo. Written by " + GENERATOR + ".",
        "photos": entries,
    }
    (out / "expected.json").write_text(json.dumps(manifest, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    write_licenses(out, entries)
    total = sum((out / e["file"]).stat().st_size for e in entries)
    print(f"{len(entries)} images, {total / 1e6:.1f} MB in {out}")


def write_licenses(out, entries):
    lines = [
        "# Licences du corpus de photos de test",
        "",
        "Toutes les images de ce dossier sont dessinées par le code de",
        f"[`{GENERATOR}`](../../{GENERATOR}), à partir d'une graine fixe (77000 + rang de l'image).",
        "Aucune ne vient d'une photo existante ni d'une banque d'images, et aucune ne représente une",
        "personne réelle : les visages sont des dessins géométriques. Le texte est écrit avec la police",
        "par défaut de Pillow (Aileron Regular, CC0).",
        "",
        "Ces images sont placées dans le domaine public :",
        "[CC0 1.0](https://creativecommons.org/publicdomain/zero/1.0/deed.fr).",
        "",
        "| Fichier | Source | Licence |",
        "|---|---|---|",
    ]
    for index, entry in enumerate(entries):
        lines.append(f"| `{entry['file']}` | générée par `{GENERATOR}`, graine {77_000 + index} | CC0 1.0 |")
    (out / "LICENSES.md").write_text("\n".join(lines) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()
