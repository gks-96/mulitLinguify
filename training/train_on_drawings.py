#!/usr/bin/env python3
"""Fine-tune the Punjabi letter model on one writer's drawings.

The live server file, src/main/resources/models/punjabi.onnx, is not changed.
This script writes training/models/trained-on-drawings/punjabi.onnx.

The run has two stages. First it repeats the font training recipe and keeps
those weights in memory. Then it fine-tunes on the admin drawings only and
picks the checkpoint with the best accuracy on rds. aman is never read.
"""

import json
import random
import sys
import unicodedata
from pathlib import Path

import numpy as np
import onnxruntime as ort
import torch
import torch.nn as nn
from PIL import Image, ImageFilter
from torch.utils.data import DataLoader, Dataset, WeightedRandomSampler

import train_letter_classifier as fonts

ROOT = Path(__file__).resolve().parents[1]
DRAWINGS = ROOT / "training" / "results" / "drawings" / "punjabi"
OUT_DIR = ROOT / "training" / "models" / "trained-on-drawings"
FONT_LABELS = ROOT / "src" / "main" / "resources" / "models" / "punjabi.labels.txt"
TRAIN_WRITER = "admin"
VAL_WRITER = "rds"
SEED = 7
FONT_EPOCHS = 8
MAX_EPOCHS = 30
PATIENCE = 6
BATCH = 32


def load_split(writer, labels):
    index = {label: i for i, label in enumerate(labels)}
    images = []
    targets = []
    skipped = []
    folder = DRAWINGS / writer
    for path in sorted(folder.rglob("*.png")):
        # Freehand pictures are writer/<letter>/. Traced pictures are writer/trace/<letter>/.
        if path.parent.parent != folder:
            continue
        code = path.parent.name
        letter = unicodedata.normalize("NFC", "".join(chr(int(part, 16)) for part in code.split("-")))
        letter = "".join(letter.split())
        if letter not in index:
            skipped.append(f"{path.name} {letter}")
            continue
        image = fonts.to_model_image(Image.open(path))
        if image is None:
            skipped.append(path.name)
            continue
        images.append(image)
        targets.append(index[letter])
    if skipped:
        print(f"{writer} skipped {len(skipped)}", flush=True)
    counts = np.bincount(targets, minlength=len(labels))
    missing = [labels[i] for i, count in enumerate(counts) if count == 0]
    if missing:
        raise SystemExit(f"{writer} has no drawings for: {' '.join(missing)}")
    print(f"{writer} {len(images)} drawings, per letter {int(counts.min())}-{int(counts.max())}", flush=True)
    return images, targets


def augment_canvas(image, rng):
    image = image.rotate(rng.uniform(-12, 12), resample=Image.BILINEAR, fillcolor=(255, 255, 255))
    scale = rng.uniform(0.9, 1.1)
    resized = image.resize(
        (max(1, int(round(image.width * scale))), max(1, int(round(image.height * scale)))),
        Image.BILINEAR,
    )
    canvas = Image.new("RGB", image.size, (255, 255, 255))
    offset_x = (image.width - resized.width) // 2 + rng.randint(-8, 8)
    offset_y = (image.height - resized.height) // 2 + rng.randint(-8, 8)
    canvas.paste(resized, (offset_x, offset_y))
    if rng.random() < 0.5:
        gray = canvas.convert("L")
        gray = gray.filter(ImageFilter.MinFilter(3) if rng.random() < 0.5 else ImageFilter.MaxFilter(3))
        canvas = gray.convert("RGB")
    return canvas


class DrawingDataset(Dataset):
    def __init__(self, images, targets, augment):
        self.images = images
        self.targets = targets
        self.augment = augment

    def __len__(self):
        return len(self.targets)

    def __getitem__(self, index):
        image = self.images[index]
        if self.augment:
            image = augment_canvas(image, random.Random())
        array = np.asarray(image, dtype=np.float32) / 255.0
        tensor = torch.from_numpy(array).permute(2, 0, 1).contiguous()
        for channel in range(3):
            tensor[channel] = (tensor[channel] - fonts.MEAN[channel]) / fonts.STD[channel]
        return tensor, int(self.targets[index])


def pretrain_on_fonts(labels, device):
    torch.manual_seed(SEED)
    np.random.seed(SEED)
    random.seed(SEED)
    faces = fonts.usable_faces(fonts.FONT_CANDIDATES["punjabi"], labels, shaped=False)
    rng = random.Random(SEED)
    images = []
    targets = []
    groups = []
    for class_index, label in enumerate(labels):
        for sample_index in range(fonts.TRAIN_PER_CLASS + fonts.VAL_PER_CLASS):
            image = None
            for _ in range(8):
                image = fonts.render_sample(label, faces[label], rng, shaped=False)
                if image is not None:
                    break
            if image is None:
                raise SystemExit(f"Could not render {label}")
            images.append(image)
            targets.append(class_index)
            groups.append("val" if sample_index >= fonts.TRAIN_PER_CLASS else "train")
    train_set = fonts.LetterDataset(
        [image for image, group in zip(images, groups) if group == "train"],
        [target for target, group in zip(targets, groups) if group == "train"],
    )
    val_set = fonts.LetterDataset(
        [image for image, group in zip(images, groups) if group == "val"],
        [target for target, group in zip(targets, groups) if group == "val"],
    )
    train_loader = DataLoader(train_set, batch_size=fonts.BATCH, shuffle=True)
    val_loader = DataLoader(val_set, batch_size=fonts.BATCH)
    model = fonts.build_model(len(labels)).to(device)
    last_prefix = f"classifier.{len(model.classifier) - 1}."
    optimizer = torch.optim.AdamW(
        [
            {"params": [param for name, param in model.named_parameters() if not name.startswith(last_prefix)], "lr": 1e-4},
            {"params": model.classifier[-1].parameters(), "lr": 1e-3},
        ],
        weight_decay=1e-4,
    )
    loss_fn = nn.CrossEntropyLoss(label_smoothing=0.05)
    best_accuracy = -1.0
    best_state = None
    for epoch in range(FONT_EPOCHS):
        model.train()
        total_loss = 0.0
        for inputs, batch_targets in train_loader:
            inputs = inputs.to(device)
            batch_targets = batch_targets.to(device)
            optimizer.zero_grad(set_to_none=True)
            loss = loss_fn(model(inputs), batch_targets)
            loss.backward()
            optimizer.step()
            total_loss += float(loss.detach()) * inputs.shape[0]
        val_accuracy, _, _ = fonts.accuracy(model, val_loader, device)
        print(
            f"font epoch {epoch + 1}/{FONT_EPOCHS} loss {total_loss / len(train_set):.4f} val {val_accuracy:.4f}",
            flush=True,
        )
        if val_accuracy > best_accuracy:
            best_accuracy = val_accuracy
            best_state = {key: value.detach().cpu().clone() for key, value in model.state_dict().items()}
    model.load_state_dict(best_state)
    print(f"font pretrain kept at {best_accuracy:.4f}", flush=True)
    return model


def fine_tune(model, labels, device):
    train_images, train_targets = load_split(TRAIN_WRITER, labels)
    val_images, val_targets = load_split(VAL_WRITER, labels)
    train_set = DrawingDataset(train_images, train_targets, augment=True)
    val_set = DrawingDataset(val_images, val_targets, augment=False)
    class_counts = np.bincount(train_targets, minlength=len(labels))
    weights = 1.0 / class_counts
    sampler = WeightedRandomSampler(
        [float(weights[target]) for target in train_targets],
        num_samples=int(class_counts.max()) * len(labels),
        replacement=True,
    )
    train_loader = DataLoader(train_set, batch_size=BATCH, sampler=sampler)
    val_loader = DataLoader(val_set, batch_size=BATCH)
    last_prefix = f"classifier.{len(model.classifier) - 1}."
    optimizer = torch.optim.AdamW(
        [
            {"params": [param for name, param in model.named_parameters() if not name.startswith(last_prefix)], "lr": 1e-5},
            {"params": model.classifier[-1].parameters(), "lr": 3e-4},
        ],
        weight_decay=1e-4,
    )
    loss_fn = nn.CrossEntropyLoss(label_smoothing=0.05)
    best_accuracy = -1.0
    best_state = None
    best_epoch = 0
    wait = 0
    for epoch in range(MAX_EPOCHS):
        model.train()
        total_loss = 0.0
        seen = 0
        for inputs, batch_targets in train_loader:
            inputs = inputs.to(device)
            batch_targets = batch_targets.to(device)
            optimizer.zero_grad(set_to_none=True)
            loss = loss_fn(model(inputs), batch_targets)
            loss.backward()
            optimizer.step()
            total_loss += float(loss.detach()) * inputs.shape[0]
            seen += inputs.shape[0]
        val_accuracy, class_correct, class_total = fonts.accuracy(model, val_loader, device)
        print(
            f"drawings epoch {epoch + 1}/{MAX_EPOCHS} loss {total_loss / max(seen, 1):.4f} rds {val_accuracy:.4f}",
            flush=True,
        )
        if val_accuracy > best_accuracy:
            best_accuracy = val_accuracy
            best_epoch = epoch + 1
            wait = 0
            best_state = {key: value.detach().cpu().clone() for key, value in model.state_dict().items()}
        else:
            wait += 1
            if wait >= PATIENCE:
                print(f"stopped after {PATIENCE} epochs without a better rds score", flush=True)
                break
    model.load_state_dict(best_state)
    OUT_DIR.mkdir(parents=True, exist_ok=True)
    torch.save(best_state, OUT_DIR / "punjabi.pt")
    val_accuracy, class_correct, class_total = fonts.accuracy(model, val_loader, device)
    weak = []
    for index, label in enumerate(labels):
        total = int(class_total[index])
        rate = float(class_correct[index]) / total if total else 0.0
        if rate < 0.5:
            weak.append(f"{label} {class_correct[index]}/{total}")
    if weak:
        print("rds letters under 0.50: " + ", ".join(weak), flush=True)
    return model, val_accuracy, best_epoch


def export(model, labels):
    model_cpu = model.to("cpu").eval()
    dummy = torch.zeros(1, 3, fonts.SIZE, fonts.SIZE)
    with torch.no_grad():
        expected = model_cpu(dummy).numpy()
    OUT_DIR.mkdir(parents=True, exist_ok=True)
    onnx_path = OUT_DIR / "punjabi.onnx"
    export_args = dict(input_names=["input"], output_names=["logits"], opset_version=17, do_constant_folding=True)
    try:
        torch.onnx.export(model_cpu, dummy, str(onnx_path), dynamo=False, **export_args)
    except TypeError:
        torch.onnx.export(model_cpu, dummy, str(onnx_path), **export_args)
    session = ort.InferenceSession(str(onnx_path), providers=["CPUExecutionProvider"])
    actual = session.run(None, {"input": dummy.numpy()})[0]
    delta = float(np.max(np.abs(expected - actual)))
    if delta > 1e-3:
        raise SystemExit(f"ONNX drifted from PyTorch by {delta}")
    (OUT_DIR / "punjabi.labels.txt").write_text("".join(label + "\n" for label in labels), encoding="utf-8")
    print(f"wrote {onnx_path}, onnx delta {delta:.6f}", flush=True)
    return delta


def main():
    if not FONT_LABELS.exists():
        raise SystemExit(f"Missing {FONT_LABELS}")
    labels = []
    for line in FONT_LABELS.read_text(encoding="utf-8").splitlines():
        letter = unicodedata.normalize("NFC", line.strip())
        letter = "".join(letter.split())
        if letter:
            labels.append(letter)
    if len(labels) != 35:
        raise SystemExit(f"Expected 35 labels, found {len(labels)}")
    device = torch.device("mps" if torch.backends.mps.is_available() else "cpu")
    print(f"training on {device}", flush=True)
    model = pretrain_on_fonts(labels, device)
    model, rds_accuracy, best_epoch = fine_tune(model, labels, device)
    delta = export(model, labels)
    report = {
        "trainWriter": TRAIN_WRITER,
        "validationWriter": VAL_WRITER,
        "testWriter": "aman",
        "testScored": False,
        "seed": SEED,
        "fontEpochs": FONT_EPOCHS,
        "bestEpoch": best_epoch,
        "rdsAccuracy": rds_accuracy,
        "onnxDelta": delta,
    }
    report_path = ROOT / "training" / "results" / "drawings-train-report.json"
    report_path.parent.mkdir(parents=True, exist_ok=True)
    report_path.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    print(json.dumps(report), flush=True)


if __name__ == "__main__":
    sys.exit(main())
