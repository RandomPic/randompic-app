#!/usr/bin/env python3
"""Runs the app's embedded model on a folder of photos, on a computer (issue #79).

The instrumented test ClassifierCorpusReportTest is the reference: it runs the app's own code on a
phone or an emulator. This script gives the same kind of figures in a few seconds, without a
phone, to choose thresholds on more photos than the test corpus, including your own: nothing is
sent anywhere, the model runs locally and the script makes no network call.

It is close to the app, not identical: the photo is resized by Pillow (bilinear), not by Android.

Usage:
  pip install ai-edge-litert numpy pillow pillow-heif
  python3 scripts/classifier-report-desktop.py                # the test corpus, testdata/photos
  python3 scripts/classifier-report-desktop.py ~/my-photos    # subfolders document/, screen/, keep/

In a folder of your own, put each photo in a subfolder named after what you expect: "document" or
"screen" for a photo to leave out, anything else for a photo to keep.
"""
import json
import re
import sys
import time
from pathlib import Path

import numpy as np
from PIL import Image
from ai_edge_litert.interpreter import Interpreter

try:
    import pillow_heif
    pillow_heif.register_heif_opener()
except ImportError:
    pass

ROOT = Path(__file__).resolve().parent.parent
MODEL = ROOT / "androidApp/src/main/assets/models/mobilenet_v2_1.0_224_quant.tflite"
LABELS = ROOT / "androidApp/src/main/assets/models/imagenet_labels.txt"
CATEGORIES = ROOT / "shared/src/commonMain/kotlin/com/randompic/media/ImageNetCategories.kt"
# What a player means by "documents" and "screens" in the test corpus (ClassifierReport.kt).
CORPUS_EXPECTED = {"document": "document", "receipt": "document", "whiteboard": "document", "screenshot": "screen"}


def labels_by_category():
    """The labels of each category, read from ImageNetCategories.kt so that both stay the same."""
    source = CATEGORIES.read_text()
    found = {}
    for labels, category in re.findall(r'listOf\(([^)]*)\)\s*\.forEach \{ put\(it, PhotoCategory\.(\w+)\) \}', source):
        for label in re.findall(r'"([^"]+)"', labels):
            found[label] = category.lower()
    if not found:
        sys.exit(f"no label found in {CATEGORIES}")
    return found


def photos(folder):
    expected_file = folder / "expected.json"
    if expected_file.exists():
        for entry in json.loads(expected_file.read_text())["photos"]:
            yield folder / entry["file"], CORPUS_EXPECTED.get(entry["category"])
    else:
        for path in sorted(folder.rglob("*")):
            if path.suffix.lower() in {".jpg", ".jpeg", ".png", ".heic", ".webp"}:
                expected = path.parent.name.lower()
                yield path, expected if expected in {"document", "screen"} else None


def main():
    folder = Path(sys.argv[1]).expanduser() if len(sys.argv) > 1 else ROOT / "testdata/photos"
    by_label = labels_by_category()
    labels = LABELS.read_text().splitlines()
    interpreter = Interpreter(model_path=str(MODEL))
    interpreter.allocate_tensors()
    tensor_in = interpreter.get_input_details()[0]
    tensor_out = interpreter.get_output_details()[0]
    scale, zero_point = tensor_out["quantization"]

    rows = []
    for path, expected in photos(folder):
        pixels = np.asarray(Image.open(path).convert("RGB").resize((224, 224), Image.BILINEAR), dtype=np.uint8)
        interpreter.set_tensor(tensor_in["index"], pixels[None])
        started = time.perf_counter()
        interpreter.invoke()
        took = (time.perf_counter() - started) * 1000
        logits = (interpreter.get_tensor(tensor_out["index"])[0].astype(np.int32) - zero_point) * scale
        probabilities = np.exp(logits - logits.max())
        probabilities /= probabilities.sum()
        sums = {}
        for index, label in enumerate(labels):
            if label in by_label:
                sums[by_label[label]] = sums.get(by_label[label], 0.0) + float(probabilities[index])
        top = [(labels[i], round(float(probabilities[i]), 2)) for i in np.argsort(-probabilities)[:3]]
        rows.append((path.relative_to(folder), expected, sums, top, took))

    print(f"{len(rows)} photos, median {sorted(r[4] for r in rows)[len(rows) // 2]:.1f} ms per photo\n")
    print("| Threshold | Category | Found | Right | Expected | Precision | Recall |")
    print("|---|---|---|---|---|---|---|")
    for threshold in [t / 10 for t in range(1, 10)]:
        for category in sorted(set(by_label.values())):
            found = [r for r in rows if r[2].get(category, 0) >= threshold]
            right = sum(1 for r in found if r[1] == category)
            wanted = sum(1 for r in rows if r[1] == category)
            precision = f"{100 * right / len(found):.0f} %" if found else "-"
            recall = f"{100 * right / wanted:.0f} %" if wanted else "-"
            print(f"| {threshold} | {category} | {len(found)} | {right} | {wanted} | {precision} | {recall} |")
    print("\n| Photo | Expected | Scores | Top labels |")
    print("|---|---|---|---|")
    for path, expected, sums, top, _ in rows:
        scores = " ".join(f"{k}={v:.2f}" for k, v in sorted(sums.items()))
        print(f"| {path} | {expected or ''} | {scores} | {', '.join(f'{l} {s}' for l, s in top)} |")


if __name__ == "__main__":
    main()
