#!/usr/bin/env python3
"""Score the same saved drawings with Cloud Vision, Tesseract, and two ONNX models.

The font model is the file the server loads:
src/main/resources/models/{course}.onnx. The drawings model, when it exists,
is training/models/trained-on-drawings/{course}.onnx. The server does not
load that folder. The results file calls them font_* and drawings_*.

Pass only the test writer's login. The training writer's drawings are a
different folder and must stay out of this run.

Example:
  python3 training/evaluate_letters.py --course punjabi --writers tester
"""

import argparse
import csv
import json
import os
import subprocess
import sys
import tempfile
import time
import unicodedata
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
MODEL_DIR = ROOT / "src" / "main" / "resources" / "models"
DRAWINGS_DIR = ROOT / "training" / "models" / "trained-on-drawings"
SIZE = 128
INNER = 96
ALPHA_MIN = 20
DARKNESS_MIN = 25
MIN_INK = 8
PAD_RATIO = 0.12
MIN_PAD = 4
MEAN = (0.485, 0.456, 0.406)
STD = (0.229, 0.224, 0.225)
VISION_HINTS = {"punjabi": "pa", "hindi": "hi", "english": "en"}
TESSERACT_LANGS = {"punjabi": "pan", "hindi": "hin", "english": "eng"}


def normalize_text(raw):
    if not raw:
        return ""
    text = unicodedata.normalize("NFC", raw)
    return "".join(text.split())


def exact_match(predicted, label):
    expected = normalize_text(label)
    got = normalize_text(predicted)
    return bool(expected) and got == expected


def folder_to_letter(folder):
    chars = []
    for piece in folder.split("-"):
        chars.append(chr(int(piece, 16)))
    return "".join(chars)


def credentials_path():
    env = os.environ.get("GOOGLE_APPLICATION_CREDENTIALS")
    if env:
        return env
    properties = ROOT / "config" / "local.properties"
    if not properties.exists():
        return ""
    for line in properties.read_text().splitlines():
        if line.startswith("spring.cloud.gcp.credentials.location="):
            return line.split("=", 1)[1].strip()
    return ""


def use_credentials():
    path = credentials_path()
    if not path:
        sys.exit("No Google credentials. Set GOOGLE_APPLICATION_CREDENTIALS or config/local.properties.")
    if not Path(path).is_file():
        sys.exit(f"Google credentials file is missing: {path}")
    os.environ["GOOGLE_APPLICATION_CREDENTIALS"] = path


def list_local(root, course, writers):
    base = Path(root) / course
    wanted = set(writers)
    drawings = []
    if not base.is_dir():
        return drawings
    for path in sorted(base.rglob("*.png")):
        parts = path.relative_to(base).parts
        # Freehand is writer/letter/file. A trace folder makes a longer path and stays out.
        if len(parts) != 3:
            continue
        writer, code, filename = parts
        if writer not in wanted:
            continue
        drawings.append(
            {
                "name": f"{course}/{writer}/{code}/{filename}",
                "writer": writer,
                "letter": normalize_text(folder_to_letter(code)),
                "file": filename,
                "local_path": path,
            }
        )
    return drawings


def list_drawings(bucket_name, course, writers):
    from google.cloud import storage

    client = storage.Client(project="multilinguify")
    wanted = set(writers)
    drawings = []
    prefix = course + "/"
    for blob in client.list_blobs(bucket_name, prefix=prefix):
        if not blob.name.endswith(".png"):
            continue
        parts = blob.name.split("/")
        # Freehand is course/writer/letter/file. Traced objects have a trace folder and stay out.
        if len(parts) != 4:
            continue
        _, writer, code, filename = parts
        if writer not in wanted:
            continue
        meta = blob.metadata or {}
        letter = meta.get("letter") or folder_to_letter(code)
        drawings.append(
            {
                "name": blob.name,
                "writer": writer,
                "letter": normalize_text(letter),
                "file": filename,
            }
        )
    drawings.sort(key=lambda item: (item["writer"], item["letter"], item["name"]))
    return drawings


def download(bucket_name, drawing, image_dir):
    destination = image_dir / drawing["writer"] / drawing["file"]
    if destination.exists() and destination.stat().st_size > 0:
        return destination
    from google.cloud import storage

    destination.parent.mkdir(parents=True, exist_ok=True)
    storage.Client(project="multilinguify").bucket(bucket_name).blob(drawing["name"]).download_to_filename(str(destination))
    return destination


def vision_text(image_path, course, cache_path):
    if cache_path.exists():
        saved = json.loads(cache_path.read_text())
        return saved.get("text", ""), False
    from google.cloud import vision

    started = time.perf_counter()
    client = vision.ImageAnnotatorClient()
    response = client.document_text_detection(
        image=vision.Image(content=image_path.read_bytes()),
        image_context=vision.ImageContext(language_hints=[VISION_HINTS[course]]),
    )
    elapsed_ms = round((time.perf_counter() - started) * 1000)
    if response.error.message:
        raise RuntimeError(response.error.message)
    annotation = response.full_text_annotation
    text = annotation.text if annotation and annotation.text else ""
    cache_path.parent.mkdir(parents=True, exist_ok=True)
    cache_path.write_text(json.dumps({"text": text, "ms": elapsed_ms}, ensure_ascii=False))
    return text, True


def tesseract_text(image_path, course, cache_path):
    if cache_path.exists():
        return cache_path.read_text(), False
    with tempfile.NamedTemporaryFile(suffix=".png") as temp:
        temp.write(image_path.read_bytes())
        temp.flush()
        completed = subprocess.run(
            ["tesseract", temp.name, "stdout", "-l", TESSERACT_LANGS[course], "--psm", "10"],
            check=False,
            capture_output=True,
            text=True,
        )
    if completed.returncode != 0:
        raise RuntimeError(completed.stderr.strip() or "tesseract failed")
    cache_path.parent.mkdir(parents=True, exist_ok=True)
    cache_path.write_text(completed.stdout)
    return completed.stdout, True


def model_input(image_path):
    import numpy as np
    from PIL import Image

    rgba = np.array(Image.open(image_path).convert("RGBA"))
    red, green, blue, alpha = rgba[:, :, 0], rgba[:, :, 1], rgba[:, :, 2], rgba[:, :, 3]
    darkness = 255 - np.minimum(np.minimum(red, green), blue)
    ink = (alpha > ALPHA_MIN) & (darkness > DARKNESS_MIN)
    if int(ink.sum()) < MIN_INK:
        return None
    ys, xs = np.where(ink)
    min_y, max_y = int(ys.min()), int(ys.max())
    min_x, max_x = int(xs.min()), int(xs.max())
    side = max(max_y - min_y + 1, max_x - min_x + 1)
    pad = max(MIN_PAD, int(round(side * PAD_RATIO)))
    height, width = ink.shape
    min_y = max(0, min_y - pad)
    min_x = max(0, min_x - pad)
    max_y = min(height - 1, max_y + pad)
    max_x = min(width - 1, max_x + pad)
    crop = np.full((max_y - min_y + 1, max_x - min_x + 1), 255, dtype=np.uint8)
    crop[ink[min_y : max_y + 1, min_x : max_x + 1]] = 0
    crop_image = Image.fromarray(crop, mode="L")
    scale = INNER / max(crop_image.height, crop_image.width)
    crop_image = crop_image.resize(
        (max(1, int(round(crop_image.width * scale))), max(1, int(round(crop_image.height * scale)))),
        Image.BILINEAR,
    )
    canvas = Image.new("RGB", (SIZE, SIZE), (255, 255, 255))
    left = (SIZE - crop_image.width) // 2
    top = (SIZE - crop_image.height) // 2
    canvas.paste(crop_image.convert("RGB"), (left, top))
    array = np.asarray(canvas, dtype=np.float32) / 255.0
    tensor = np.transpose(array, (2, 0, 1))
    for channel in range(3):
        tensor[channel] = (tensor[channel] - MEAN[channel]) / STD[channel]
    return tensor.reshape(1, 3, SIZE, SIZE)


def load_labels(model_path, fallback):
    sidecar = model_path.with_suffix(".labels.txt")
    path = sidecar if sidecar.exists() else fallback
    return [normalize_text(line) for line in path.read_text().splitlines() if line.strip()]


def predict(session, labels, image_path):
    features = model_input(image_path)
    if features is None:
        return "", 0.0
    import numpy as np

    logits = session.run(None, {"input": features})[0][0]
    shifted = logits - np.max(logits)
    scores = np.exp(shifted)
    scores = scores / np.sum(scores)
    index = int(np.argmax(scores))
    return labels[index], float(scores[index])


def open_session(model_path):
    import onnxruntime as ort

    return ort.InferenceSession(str(model_path), providers=["CPUExecutionProvider"])


def rate(rows, column):
    scored = [row for row in rows if row[column] != ""]
    if not scored:
        return None
    correct = sum(row[column] == "yes" for row in scored)
    return correct, len(scored)


def write_summary(rows, path, drawings_present):
    lines = [f"images: {len(rows)}"]
    for name, column in (
        ("cloud vision", "vision_correct"),
        ("tesseract", "tesseract_correct"),
        ("font model", "font_correct"),
        ("drawings model", "drawings_correct"),
    ):
        result = rate(rows, column)
        if result is None:
            reason = "not trained yet" if name == "drawings model" and not drawings_present else "not run"
            lines.append(f"{name}: {reason}")
            continue
        correct, total = result
        lines.append(f"{name}: {correct}/{total} = {correct / total:.1%}")
    path.write_text("\n".join(lines) + "\n")
    print("\n".join(lines))


def evaluate(args):
    use_credentials()
    writers = [item.strip() for item in args.writers.split(",") if item.strip()]
    if not writers:
        sys.exit("Pass the test writer with --writers. Leave the training writer out.")
    if not args.skip_tesseract:
        try:
            tesseract = subprocess.run(["tesseract", "--version"], capture_output=True)
        except FileNotFoundError:
            tesseract = None
        if tesseract is None or tesseract.returncode != 0:
            sys.exit("Tesseract is not installed. Install it, or rerun with --skip-tesseract.")
    out = Path(args.out)
    image_dir = out / "images" / args.course
    vision_dir = out / "vision" / args.course
    tess_dir = out / "tesseract" / args.course
    if args.local_root:
        drawings = list_local(args.local_root, args.course, writers)
        empty_where = f"{args.local_root}/{args.course}/"
    else:
        drawings = list_drawings(args.bucket, args.course, writers)
        empty_where = f"gs://{args.bucket}/{args.course}/"
    if args.limit:
        drawings = drawings[: args.limit]
    if not drawings:
        sys.exit(f"No drawings for {', '.join(writers)} in {empty_where}")

    font_path = Path(args.font_model)
    drawings_path = Path(args.drawings_model)
    if not font_path.exists():
        sys.exit(f"Font model is missing: {font_path}")
    font_session = open_session(font_path)
    font_labels = load_labels(font_path, font_path.with_suffix(".labels.txt"))
    drawings_session = None
    drawings_labels = None
    if drawings_path.exists():
        drawings_session = open_session(drawings_path)
        drawings_labels = load_labels(drawings_path, font_path.with_suffix(".labels.txt"))
    else:
        print(f"Drawings model is not in {drawings_path}. That column will be empty.")

    rows = []
    for drawing in drawings:
        image_path = drawing["local_path"] if drawing.get("local_path") else download(args.bucket, drawing, image_dir)
        row = {
            "object": drawing["name"],
            "writer": drawing["writer"],
            "letter": drawing["letter"],
            "vision_text": "",
            "vision_correct": "",
            "vision_empty": "",
            "tesseract_text": "",
            "tesseract_correct": "",
            "tesseract_empty": "",
            "font_letter": "",
            "font_correct": "",
            "font_probability": "",
            "drawings_letter": "",
            "drawings_correct": "",
            "drawings_probability": "",
        }
        if not args.skip_vision:
            text, called = vision_text(image_path, args.course, vision_dir / (drawing["file"] + ".json"))
            normalized = normalize_text(text)
            row["vision_text"] = normalized
            row["vision_empty"] = "yes" if not normalized else "no"
            row["vision_correct"] = "yes" if exact_match(normalized, drawing["letter"]) else "no"
            if called:
                print(f"vision {drawing['name']} -> {normalized or '(empty)'}")
        if not args.skip_tesseract:
            text, called = tesseract_text(image_path, args.course, tess_dir / (drawing["file"] + ".txt"))
            normalized = normalize_text(text)
            row["tesseract_text"] = normalized
            row["tesseract_empty"] = "yes" if not normalized else "no"
            row["tesseract_correct"] = "yes" if exact_match(normalized, drawing["letter"]) else "no"
            if called:
                print(f"tesseract {drawing['name']} -> {normalized or '(empty)'}")
        letter, probability = predict(font_session, font_labels, image_path)
        row["font_letter"] = letter
        row["font_probability"] = f"{probability:.4f}"
        row["font_correct"] = "yes" if exact_match(letter, drawing["letter"]) else "no"
        if drawings_session is not None:
            letter, probability = predict(drawings_session, drawings_labels, image_path)
            row["drawings_letter"] = letter
            row["drawings_probability"] = f"{probability:.4f}"
            row["drawings_correct"] = "yes" if exact_match(letter, drawing["letter"]) else "no"
        rows.append(row)

    out.mkdir(parents=True, exist_ok=True)
    csv_path = out / f"{args.course}-comparison.csv"
    with csv_path.open("w", newline="") as handle:
        writer = csv.DictWriter(handle, fieldnames=list(rows[0].keys()))
        writer.writeheader()
        writer.writerows(rows)
    write_summary(rows, out / f"{args.course}-summary.txt", drawings_session is not None)
    print(f"Wrote {csv_path}")


def parse_args():
    parser = argparse.ArgumentParser(description="Compare Vision, Tesseract, and the two letter models.")
    parser.add_argument("--course", default="punjabi", choices=sorted(VISION_HINTS))
    parser.add_argument("--writers", required=True, help="Test writer logins, comma-separated. Do not include the training writer.")
    parser.add_argument("--bucket", default="multilinguify-drawings")
    parser.add_argument("--local-root", default="", help="Read PNGs from this folder instead of the bucket. Layout: course/writer/code/file.png")
    parser.add_argument("--out", default=str(ROOT / "training" / "results"))
    parser.add_argument("--font-model", default="")
    parser.add_argument("--drawings-model", default="")
    parser.add_argument("--limit", type=int, default=0)
    parser.add_argument("--skip-vision", action="store_true")
    parser.add_argument("--skip-tesseract", action="store_true")
    args = parser.parse_args()
    if not args.font_model:
        args.font_model = str(MODEL_DIR / f"{args.course}.onnx")
    if not args.drawings_model:
        args.drawings_model = str(DRAWINGS_DIR / f"{args.course}.onnx")
    return args


if __name__ == "__main__":
    evaluate(parse_args())
