"""The recipe `dinov2s-224-v1`: phone and edge must get the same numbers from the same photo."""

import base64
import json
import os
import struct
import subprocess
import sys
from fractions import Fraction
from hashlib import sha256
from math import floor
from pathlib import Path

import cv2
import numpy as np
import pytest
from contract import DOCUMENT

from artlens_edge.config import ConfigError
from artlens_edge.vision import phone
from artlens_edge.vision.images import UnreadableImage, decode, fit, scaled, thumbnail
from artlens_edge.vision.phone import EMBEDDING_VERSION, MODEL_FILE, PhoneModel, prepare

MODELS = Path(os.environ.get("MODELS_DIR") or "/models")
DATA = Path(__file__).parent / "data"
BORDER = (124, 116, 104)

needs_the_model = pytest.mark.skipif(not (MODELS / MODEL_FILE).is_file(), reason=f"{MODEL_FILE} is not in models/")


def png(rgb: np.ndarray) -> bytes:
    return cv2.imencode(".png", rgb[..., ::-1])[1].tobytes()


def levels(tensor: np.ndarray) -> np.ndarray:
    """From the input of the model back to RGB levels 0-255, height x width x 3."""
    mean, std = np.array([0.485, 0.456, 0.406]), np.array([0.229, 0.224, 0.225])
    return (tensor[0].transpose(1, 2, 0) * std + mean) * 255


# --- Preparation of the photo, without the model


def test_every_pixel_of_a_reduced_photo():
    photo = np.random.default_rng(1).integers(0, 256, (224, 448, 3), np.uint8)
    tensor = prepare(png(photo))
    assert (tensor.shape, tensor.dtype) == ((1, 3, 224, 224), np.float32)
    square = levels(tensor)
    # Half size: every pixel is the mean of 2 x 2 pixels. Above and below there is the border.
    means = photo.reshape(112, 2, 224, 2, 3).mean(axis=(1, 3))
    assert np.abs(square[56:168] - means).max() < 0.51
    for side in (square[:56], square[168:]):
        assert np.abs(side - BORDER).max() < 0.001


@pytest.mark.parametrize(
    ("shape", "box"),
    [
        ((852, 1280), (37, 0, 149, 224)),
        ((1280, 852), (0, 37, 224, 149)),
        ((1650, 1920), (15, 0, 193, 224)),  # 192.5 becomes 193. Example given by the developer of the app.
        ((45, 320), (96, 0, 32, 224)),  # 31.5 becomes 32. With decimals it would be 31.
    ],
)
def test_the_extra_pixel_of_an_odd_border_is_at_the_end(shape, box):
    top, left, height, width = box
    square = levels(prepare(png(np.full((*shape, 3), 255, np.uint8))))
    inside = np.zeros((224, 224), bool)
    inside[top : top + height, left : left + width] = True
    assert np.abs(square[inside] - 255).max() < 0.001
    assert np.abs(square[~inside] - BORDER).max() < 0.001


def test_channels_are_red_green_blue():
    red = np.zeros((224, 224, 3), np.uint8)
    red[..., 0] = 255
    values = prepare(png(red))[0, :, 100, 100]
    assert values == pytest.approx([(1 - 0.485) / 0.229, -0.456 / 0.224, -0.406 / 0.225])


@pytest.mark.parametrize(
    ("size", "expected"), [((4000, 3000), (224, 168)), ((10, 5), (224, 112)), ((3000, 1), (224, 1)), ((960, 717), (224, 167))]
)
def test_sizes(size, expected):
    assert fit(np.zeros((*size, 3), np.uint8), 224).shape[:2] == expected


def test_exactly_half_always_goes_up():
    for longest in range(1, 1300):
        for length in range(1, longest + 1):
            exact = Fraction(length * 224, longest)
            assert scaled(length, 224, longest) == max(1, floor(exact + Fraction(1, 2)))


@pytest.mark.parametrize(
    ("orientation", "turn"),
    [
        (1, lambda p: p), (2, lambda p: p[:, ::-1]), (3, lambda p: p[::-1, ::-1]), (4, lambda p: p[::-1]),
        (5, lambda p: p.transpose(1, 0, 2)), (6, lambda p: np.rot90(p, -1)),
        (7, lambda p: p[::-1, ::-1].transpose(1, 0, 2)), (8, lambda p: np.rot90(p)),
    ],
)  # fmt: skip
def test_exif_orientation(orientation, turn):
    photo = cv2.resize(np.random.default_rng(2).integers(0, 256, (6, 9, 3), np.uint8), (90, 60))
    plain = cv2.imencode(".jpg", photo)[1].tobytes()
    # One EXIF tag, 0x0112, placed right after the start of the JPEG file.
    exif = b"Exif\0\0" + b"MM\0*" + struct.pack(">IHHHIHHI", 8, 1, 0x0112, 3, 1, orientation, 0, 0)
    turned = plain[:2] + b"\xff\xe1" + struct.pack(">H", len(exif) + 2) + exif + plain[2:]
    assert np.array_equal(decode(turned), turn(decode(plain)))


@pytest.mark.parametrize("data", [b"", b"not an image", b"\xff\xd8\xff\xe0"])
def test_unreadable_images(data):
    for function in (decode, prepare, thumbnail):
        with pytest.raises(UnreadableImage):
            function(data)


# --- The model


def test_the_recipe_is_the_one_of_the_contract():
    text = DOCUMENT["components"]["schemas"]["EmbeddingVersion"]["description"]
    for value in (f"`{EMBEDDING_VERSION}`", f"`{MODEL_FILE}`", f"`{phone._MODEL_SHA256}`"):
        assert value in text


def test_a_missing_or_different_file_is_reported(tmp_path, env):
    with pytest.raises(ConfigError, match=f"MODELS_DIR: {MODEL_FILE} is missing"):
        PhoneModel(tmp_path)
    (tmp_path / MODEL_FILE).write_bytes(b"another model")
    with pytest.raises(ConfigError, match="is not the file used by the app"):
        PhoneModel(tmp_path)
    result = subprocess.run(
        [sys.executable, "-m", "artlens_edge"],
        env=os.environ | env | {"MODELS_DIR": str(tmp_path)}, capture_output=True, text=True, timeout=30,
    )  # fmt: skip
    assert (result.returncode, "Traceback" in result.stderr) == (2, False)
    assert "is not the file used by the app" in result.stderr


@needs_the_model
def test_same_photo_same_embedding_as_on_the_phone():
    """`phone_sample.json` was computed by the app on a real phone. The contract asks for at least 0.99."""
    sample = json.loads((DATA / "phone_sample.json").read_text(encoding="utf-8"))
    photo = (DATA / "phone_sample.jpg").read_bytes()
    assert sha256(photo).hexdigest() == sample["photo"]["sha256"]
    assert (sample["embedding_version"], sample["model_sha256"]) == (EMBEDDING_VERSION, phone._MODEL_SHA256)
    model = PhoneModel(MODELS)
    embedding = model.embed(photo)
    here = np.frombuffer(embedding, "<f4")
    on_the_phone = np.frombuffer(base64.b64decode(sample["embedding_b64"]), "<f4")
    print(f"similarity with the phone: {here @ on_the_phone:.4f}")
    assert here.shape == (384,)
    assert np.linalg.norm(here) == pytest.approx(1, abs=1e-5)
    assert here @ on_the_phone >= 0.99
    assert model.embed(photo) == embedding
