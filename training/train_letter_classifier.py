#!/usr/bin/env python3
"""Train one MobileNetV3-Small classifier per course and export ONNX.

The synthetic drawings are black ink on white. The same crop, scale, and
ImageNet normalization are applied in LetterImagePreprocessor on the server.
"""

import json
import random
import re
import subprocess
import sys
import tempfile
from pathlib import Path

import numpy as np
import onnxruntime as ort
import torch
import torch.nn as nn
from PIL import Image, ImageDraw, ImageFilter, ImageFont
from torch.utils.data import DataLoader, Dataset
from torchvision import models

ROOT = Path(__file__).resolve().parents[1]
HELPER_SOURCE = Path(__file__).with_name("GlyphRenderer.swift")
HELPER_BIN = Path("/tmp/glyph-renderer")
CHARACTER_JS = Path(
    "/Users/gurki/Documents/intellij-workspace/multilinguify/constants/character.js"
)
MODEL_DIR = ROOT / "src" / "main" / "resources" / "models"
SAMPLE_DIR = Path("/tmp/letter-samples")

SIZE = 128
INNER = 96
ALPHA_MIN = 20
DARKNESS_MIN = 25
MIN_INK = 8
PAD_RATIO = 0.12
MIN_PAD = 4
MEAN = (0.485, 0.456, 0.406)
STD = (0.229, 0.224, 0.225)
TRAIN_PER_CLASS = 120
VAL_PER_CLASS = 24
EPOCHS = 8
BATCH = 64
SEED = 7

LATIN_FONTS = [
    "/System/Library/Fonts/Helvetica.ttc",
    "/System/Library/Fonts/HelveticaNeue.ttc",
    "/System/Library/Fonts/Avenir.ttc",
    "/System/Library/Fonts/Avenir Next.ttc",
    "/System/Library/Fonts/Noteworthy.ttc",
    "/System/Library/Fonts/MarkerFelt.ttc",
    "/System/Library/Fonts/Supplemental/Arial.ttf",
    "/System/Library/Fonts/Supplemental/Arial Bold.ttf",
    "/System/Library/Fonts/Supplemental/Times New Roman.ttf",
    "/System/Library/Fonts/Supplemental/Times New Roman Bold.ttf",
    "/System/Library/Fonts/Supplemental/Georgia.ttf",
    "/System/Library/Fonts/Supplemental/Georgia Bold.ttf",
    "/System/Library/Fonts/Supplemental/Verdana.ttf",
    "/System/Library/Fonts/Supplemental/Verdana Bold.ttf",
    "/System/Library/Fonts/Supplemental/Trebuchet MS.ttf",
    "/System/Library/Fonts/Supplemental/Courier New.ttf",
    "/System/Library/Fonts/Supplemental/ChalkboardSE.ttc",
    "/System/Library/Fonts/Supplemental/Bradley Hand Bold.ttf",
]
GURMUKHI_FONTS = [
    "/System/Library/Fonts/MuktaMahee.ttc",
    "/System/Library/Fonts/Supplemental/Gurmukhi.ttf",
    "/System/Library/Fonts/Supplemental/Gurmukhi MN.ttc",
    "/System/Library/Fonts/Supplemental/Gurmukhi Sangam MN.ttc",
]
DEVANAGARI_FONTS = [
    "/System/Library/Fonts/Supplemental/Devanagari Sangam MN.ttc",
    "/System/Library/Fonts/Supplemental/DevanagariMT.ttc",
    "/System/Library/Fonts/Supplemental/ITFDevanagari.ttc",
    "/System/Library/Fonts/Kohinoor.ttc",
]
FONT_CANDIDATES = {
    "english": LATIN_FONTS,
    "punjabi": GURMUKHI_FONTS,
    "hindi": DEVANAGARI_FONTS,
}


def load_courses():
    text = CHARACTER_JS.read_text(encoding="utf-8")
    courses = {}
    for name in ("english", "punjabi", "hindi"):
        match = re.search(rf"{name}:\s*\{{(.*?)\n  \}},", text, re.S)
        if not match:
            raise SystemExit(f"Could not find {name} in {CHARACTER_JS}")
        labels = re.findall(r'character:\s*"([^"]+)"', match.group(1))
        if not labels:
            raise SystemExit(f"No letters found for {name}")
        courses[name] = labels
    return courses


def font_faces(path):
    faces = []
    for index in range(8):
        try:
            faces.append(ImageFont.truetype(path, 180, index=index))
        except OSError:
            break
    return faces


class CoreTextRenderer:
    """Shapes conjuncts such as क्ष with Core Text. Pillow draws those as separate letters."""

    def __init__(self):
        if (not HELPER_BIN.exists()) or HELPER_SOURCE.stat().st_mtime > HELPER_BIN.stat().st_mtime:
            sdk = subprocess.check_output(["xcrun", "--show-sdk-path"], text=True).strip()
            subprocess.check_call(
                [
                    "swiftc",
                    "-O",
                    "-sdk",
                    sdk,
                    "-framework",
                    "AppKit",
                    "-framework",
                    "CoreText",
                    str(HELPER_SOURCE),
                    "-o",
                    str(HELPER_BIN),
                ]
            )
        self.proc = subprocess.Popen(
            [str(HELPER_BIN)],
            stdin=subprocess.PIPE,
            stdout=subprocess.PIPE,
            text=True,
        )

    def glyph(self, path, index, size, character):
        with tempfile.NamedTemporaryFile(suffix=".png", delete=False) as handle:
            out_path = handle.name
        line = f"{path}\t{index}\t{size}\t{character}\t{out_path}\n"
        self.proc.stdin.write(line)
        self.proc.stdin.flush()
        reply = self.proc.stdout.readline().strip()
        image_path = Path(out_path)
        if reply != "OK" or not image_path.exists():
            image_path.unlink(missing_ok=True)
            return None
        image = Image.open(image_path).convert("L")
        image.load()
        image_path.unlink(missing_ok=True)
        return image

    def close(self):
        if self.proc.poll() is None:
            self.proc.stdin.write("QUIT\n")
            self.proc.stdin.flush()
            self.proc.wait(timeout=5)


CORE_TEXT = None


def coretext_glyph(path, index, size, character):
    global CORE_TEXT
    if CORE_TEXT is None:
        CORE_TEXT = CoreTextRenderer()
    image = CORE_TEXT.glyph(path, index, size, character)
    if image is None:
        return None
    ink = np.array(image) < (255 - DARKNESS_MIN)
    ink_count = int(ink.sum())
    if ink_count < MIN_INK or ink_count > ink.size * 0.85:
        return None
    return image


def glyph_image(font, character):
    try:
        bbox = font.getbbox(character)
    except OSError:
        return None
    if not bbox:
        return None
    width = bbox[2] - bbox[0]
    height = bbox[3] - bbox[1]
    if width < 4 or height < 4:
        return None
    image = Image.new("L", (width + 16, height + 16), 255)
    draw = ImageDraw.Draw(image)
    draw.text((8 - bbox[0], 8 - bbox[1]), character, font=font, fill=0)
    ink = np.array(image) < (255 - DARKNESS_MIN)
    ink_count = int(ink.sum())
    if ink_count < MIN_INK or ink_count > ink.size * 0.85:
        return None
    return image


def usable_faces(paths, labels, shaped=False):
    found = {label: [] for label in labels}
    for path in paths:
        if not Path(path).exists():
            continue
        for index, probe in enumerate(font_faces(path)):
            supported = []
            for label in labels:
                if shaped:
                    drawn = coretext_glyph(path, index, 180, label)
                else:
                    drawn = glyph_image(probe, label)
                if drawn is not None:
                    supported.append(label)
            if supported:
                for label in supported:
                    found[label].append((path, index))
    missing = [label for label, faces in found.items() if not faces]
    if missing:
        raise SystemExit("No font could draw: " + " ".join(missing))
    return found


def vary_thickness(image, rng):
    choice = rng.choice(["same", "thicker", "thinner"])
    if choice == "thicker":
        return image.filter(ImageFilter.MinFilter(rng.choice([3, 5])))
    if choice == "thinner":
        return image.filter(ImageFilter.MaxFilter(3))
    return image


def render_sample(label, faces, rng, shaped=False):
    path, index = rng.choice(faces)
    size = rng.randint(140, 220)
    if shaped:
        glyph = coretext_glyph(path, index, size, label)
        if glyph is None:
            glyph = coretext_glyph(path, index, 180, label)
    else:
        font = ImageFont.truetype(path, size, index=index)
        glyph = glyph_image(font, label)
        if glyph is None:
            font = ImageFont.truetype(path, 180, index=index)
            glyph = glyph_image(font, label)
    if glyph is None:
        return None
    glyph = vary_thickness(glyph, rng)
    stretch_x = rng.uniform(0.82, 1.18)
    stretch_y = rng.uniform(0.82, 1.18)
    stretched = (
        max(1, int(glyph.width * stretch_x)),
        max(1, int(glyph.height * stretch_y)),
    )
    glyph = glyph.resize(stretched, Image.BILINEAR)
    glyph = glyph.rotate(rng.uniform(-14, 14), resample=Image.BILINEAR, fillcolor=255)
    if rng.random() < 0.35:
        glyph = glyph.filter(ImageFilter.GaussianBlur(radius=rng.uniform(0.2, 0.7)))
    return to_model_image(glyph.convert("RGBA"))


def to_model_image(image):
    """Crop the ink, scale the long side to INNER, and center it on SIZE white."""
    rgba = np.array(image.convert("RGBA"))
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
    new_size = (
        max(1, int(round(crop_image.width * scale))),
        max(1, int(round(crop_image.height * scale))),
    )
    crop_image = crop_image.resize(new_size, Image.BILINEAR)
    canvas = Image.new("RGB", (SIZE, SIZE), (255, 255, 255))
    left = (SIZE - crop_image.width) // 2
    top = (SIZE - crop_image.height) // 2
    canvas.paste(crop_image.convert("RGB"), (left, top))
    return canvas


class LetterDataset(Dataset):
    def __init__(self, images, targets):
        self.images = images
        self.targets = targets

    def __len__(self):
        return len(self.targets)

    def __getitem__(self, index):
        array = np.asarray(self.images[index], dtype=np.float32) / 255.0
        tensor = torch.from_numpy(array).permute(2, 0, 1)
        for channel in range(3):
            tensor[channel] = (tensor[channel] - MEAN[channel]) / STD[channel]
        return tensor, int(self.targets[index])


def build_model(class_count):
    model = models.mobilenet_v3_small(weights=models.MobileNet_V3_Small_Weights.DEFAULT)
    linear_indexes = [i for i, layer in enumerate(model.classifier) if isinstance(layer, nn.Linear)]
    last = linear_indexes[-1]
    in_features = model.classifier[last].in_features
    model.classifier[last] = nn.Linear(in_features, class_count)
    return model


def accuracy(model, loader, device):
    model.eval()
    correct = 0
    total = 0
    class_correct = None
    class_total = None
    with torch.no_grad():
        for inputs, targets in loader:
            inputs = inputs.to(device)
            targets = targets.to(device)
            predicted = model(inputs).argmax(dim=1)
            correct += int((predicted == targets).sum())
            total += targets.shape[0]
            if class_correct is None:
                class_count = model.classifier[-1].out_features
                class_correct = np.zeros(class_count, dtype=np.int64)
                class_total = np.zeros(class_count, dtype=np.int64)
            for truth, guess in zip(targets.tolist(), predicted.tolist()):
                class_total[truth] += 1
                if truth == guess:
                    class_correct[truth] += 1
    return correct / max(total, 1), class_correct, class_total


def train_course(course, labels, faces, device, shaped=False):
    rng = random.Random(SEED)
    images = []
    targets = []
    split = []
    for class_index, label in enumerate(labels):
        for sample_index in range(TRAIN_PER_CLASS + VAL_PER_CLASS):
            image = None
            for _ in range(8):
                image = render_sample(label, faces[label], rng, shaped=shaped)
                if image is not None:
                    break
            if image is None:
                raise SystemExit(f"Could not render {course} {label}")
            images.append(image)
            targets.append(class_index)
            split.append("val" if sample_index >= TRAIN_PER_CLASS else "train")
            if sample_index == 0:
                SAMPLE_DIR.mkdir(parents=True, exist_ok=True)
                image.save(SAMPLE_DIR / f"{course}-{class_index}.png")

    train_set = LetterDataset(
        [image for image, group in zip(images, split) if group == "train"],
        [target for target, group in zip(targets, split) if group == "train"],
    )
    val_set = LetterDataset(
        [image for image, group in zip(images, split) if group == "val"],
        [target for target, group in zip(targets, split) if group == "val"],
    )
    train_loader = DataLoader(train_set, batch_size=BATCH, shuffle=True)
    val_loader = DataLoader(val_set, batch_size=BATCH)

    model = build_model(len(labels)).to(device)
    head = model.classifier[-1].parameters()
    last_prefix = f"classifier.{len(model.classifier) - 1}."
    backbone = [param for name, param in model.named_parameters() if not name.startswith(last_prefix)]
    optimizer = torch.optim.AdamW(
        [
            {"params": backbone, "lr": 1e-4},
            {"params": head, "lr": 1e-3},
        ],
        weight_decay=1e-4,
    )
    loss_fn = nn.CrossEntropyLoss(label_smoothing=0.05)

    best_accuracy = -1.0
    best_state = None
    for epoch in range(EPOCHS):
        model.train()
        total_loss = 0.0
        for inputs, targets_batch in train_loader:
            inputs = inputs.to(device)
            targets_batch = targets_batch.to(device)
            optimizer.zero_grad(set_to_none=True)
            loss = loss_fn(model(inputs), targets_batch)
            loss.backward()
            optimizer.step()
            total_loss += float(loss.detach()) * inputs.shape[0]
        val_accuracy, _, _ = accuracy(model, val_loader, device)
        print(
            f"{course} epoch {epoch + 1}/{EPOCHS} "
            f"loss {total_loss / len(train_set):.4f} val {val_accuracy:.4f}",
            flush=True,
        )
        if val_accuracy > best_accuracy:
            best_accuracy = val_accuracy
            best_state = {key: value.detach().cpu().clone() for key, value in model.state_dict().items()}

    model.load_state_dict(best_state)
    val_accuracy, class_correct, class_total = accuracy(model, val_loader, device)
    weak = []
    for index, label in enumerate(labels):
        seen = int(class_total[index])
        rate = float(class_correct[index]) / seen if seen else 0.0
        if rate < 0.9:
            weak.append(f"{label} {rate:.2f}")
    if weak:
        print(course + " letters under 0.90 val accuracy: " + ", ".join(weak), flush=True)

    model_cpu = model.to("cpu").eval()
    dummy = torch.zeros(1, 3, SIZE, SIZE)
    with torch.no_grad():
        expected = model_cpu(dummy).numpy()
    onnx_path = MODEL_DIR / f"{course}.onnx"
    export_args = dict(
        input_names=["input"],
        output_names=["logits"],
        opset_version=17,
        do_constant_folding=True,
    )
    try:
        torch.onnx.export(model_cpu, dummy, str(onnx_path), dynamo=False, **export_args)
    except TypeError:
        torch.onnx.export(model_cpu, dummy, str(onnx_path), **export_args)
    session = ort.InferenceSession(str(onnx_path), providers=["CPUExecutionProvider"])
    actual = session.run(None, {"input": dummy.numpy()})[0]
    delta = float(np.max(np.abs(expected - actual)))
    if delta > 1e-3:
        raise SystemExit(f"{course} ONNX drifted from PyTorch by {delta}")
    (MODEL_DIR / f"{course}.labels.txt").write_text(
        "".join(label + "\n" for label in labels),
        encoding="utf-8",
    )
    print(f"{course} val accuracy {val_accuracy:.4f}, onnx delta {delta:.6f}", flush=True)
    return {"course": course, "valAccuracy": val_accuracy, "onnxDelta": delta, "letters": len(labels)}


def main():
    courses = load_courses()
    for name, labels in courses.items():
        print(f"{name}: {len(labels)} letters", flush=True)
    MODEL_DIR.mkdir(parents=True, exist_ok=True)
    (MODEL_DIR / "preprocess.json").write_text(
        json.dumps(
            {
                "size": SIZE,
                "inner": INNER,
                "alphaMin": ALPHA_MIN,
                "darknessMin": DARKNESS_MIN,
                "minInkPixels": MIN_INK,
                "padRatio": PAD_RATIO,
                "minPad": MIN_PAD,
                "mean": list(MEAN),
                "std": list(STD),
                "inputName": "input",
                "outputName": "logits",
            },
            indent=2,
        )
        + "\n",
        encoding="utf-8",
    )
    device = torch.device("mps" if torch.backends.mps.is_available() else "cpu")
    print(f"training on {device}", flush=True)
    selected = sys.argv[1:] or list(courses)
    report_path = MODEL_DIR / "training-report.json"
    previous = json.loads(report_path.read_text(encoding="utf-8")) if report_path.exists() else []
    report = [row for row in previous if row.get("course") not in selected]
    for course in selected:
        labels = courses[course]
        torch.manual_seed(SEED)
        np.random.seed(SEED)
        shaped = course == "hindi"
        faces = usable_faces(FONT_CANDIDATES[course], labels, shaped=shaped)
        report.append(train_course(course, labels, faces, device, shaped=shaped))
    if CORE_TEXT is not None:
        CORE_TEXT.close()
    (MODEL_DIR / "training-report.json").write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    print(json.dumps(report), flush=True)


if __name__ == "__main__":
    main()
