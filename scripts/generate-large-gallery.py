#!/usr/bin/env python3
"""Draws a big synthetic gallery of tiny dated photos (issue #77).

It measures what grows with the size of a real gallery: reading MediaStore or PhotoKit, the
draw up to the minimum, and the incremental analysis cache (#37). Each image is a small JPEG
with its date in the EXIF tags, spread over five years and over a few albums, plus an
expected.json manifest in the format of testdata/photos/, so that
scripts/seed-android-gallery.sh and scripts/seed-ios-simulator.sh can push it.

Usage:
    pip install pillow
    python3 scripts/generate-large-gallery.py [--count 5000] [--seed 5000] [output-dir]

The output (build/large-gallery/ by default) is not committed: draw it again when needed.
The same count and seed always give the same files.
"""

import argparse
import datetime as dt
import json
import random
from pathlib import Path

from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parent.parent
ALBUMS = [("Camera", 70), ("Screenshots", 12), ("WhatsApp Images", 12), ("Download", 3), ("Vacances", 3)]


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--count", type=int, default=5000)
    parser.add_argument("--seed", type=int, default=5000)
    parser.add_argument("out", nargs="?", default=str(ROOT / "build" / "large-gallery"))
    args = parser.parse_args()

    out = Path(args.out)
    out.mkdir(parents=True, exist_ok=True)
    for old in out.glob("gallery-*.jpg"):
        old.unlink()
    rng = random.Random(args.seed)
    start = dt.datetime(2022, 1, 1, tzinfo=dt.timezone.utc)
    span = int((dt.datetime(2026, 11, 30, tzinfo=dt.timezone.utc) - start).total_seconds())
    albums = [name for name, _ in ALBUMS]
    weights = [weight for _, weight in ALBUMS]
    photos = []
    width = len(str(args.count))
    for index in range(args.count):
        when = start + dt.timedelta(seconds=rng.randrange(span))
        album = rng.choices(albums, weights)[0]
        img = Image.new("RGB", (64, 48), tuple(rng.randrange(256) for _ in range(3)))
        draw = ImageDraw.Draw(img)
        draw.ellipse([rng.randrange(40), rng.randrange(30), 40 + rng.randrange(24), 30 + rng.randrange(18)],
                     fill=tuple(rng.randrange(256) for _ in range(3)))
        exif = Image.Exif()
        stamp = when.strftime("%Y:%m:%d %H:%M:%S")
        exif[0x0132] = stamp
        exif.get_ifd(0x8769)[0x9003] = stamp
        name = f"gallery-{index:0{width}d}.jpg"
        img.save(out / name, "JPEG", quality=70, exif=exif.tobytes())
        photos.append({
            "file": name,
            "category": "synthetic",
            "variant": None,
            "album": album,
            "takenAt": when.strftime("%Y-%m-%dT%H:%M:%SZ"),
            "exif": True,
            "gps": False,
        })
    manifest = {
        "description": f"Synthetic gallery of {args.count} photos (seed {args.seed}), "
                       "written by scripts/generate-large-gallery.py.",
        "photos": photos,
    }
    (out / "expected.json").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
    print(f"{args.count} photos in {out}")


if __name__ == "__main__":
    main()
