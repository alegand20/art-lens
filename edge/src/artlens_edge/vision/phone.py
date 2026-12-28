"""Embeddings for the phone: recipe `dinov2s-224-v1` of `contracts/openapi.yaml`.

The app computes the embedding of the photo with the same recipe and the same model file, then compares it
with those of the references. Any change here, also one pixel, needs a new version agreed with the app.
"""

from hashlib import sha256
from pathlib import Path
from typing import Protocol

import numpy as np
import onnxruntime

from ..config import ConfigError
from .images import decode, fit

EMBEDDING_VERSION = "dinov2s-224-v1"
MODEL_FILE = "dinov2s_224_int8.onnx"
_MODEL_SHA256 = "6706ddb6700730fb8634b9666e903600a4d223acc4bea90c37e6aba49e494336"

_SIDE = 224
_BORDER = (124, 116, 104)
_MEAN = np.array([0.485, 0.456, 0.406], np.float32)
_STD = np.array([0.229, 0.224, 0.225], np.float32)


class Embedder(Protocol):
    # Two embeddings can be compared only when the version is the same.
    version: str

    def embed(self, image: bytes) -> bytes:
        """`float32` numbers, little-endian. Raises `UnreadableImage`."""


def prepare(image: bytes) -> np.ndarray:
    """The whole picture on a square, normalised, as 1 x 3 x 224 x 224."""
    pixels = fit(decode(image), _SIDE)
    height, width = pixels.shape[:2]
    # When the border is odd, the extra pixel goes to the bottom or to the right, as on the phone.
    top, left = (_SIDE - height) // 2, (_SIDE - width) // 2
    square = np.full((_SIDE, _SIDE, 3), _BORDER, np.uint8)
    square[top : top + height, left : left + width] = pixels
    normalised = (square.astype(np.float32) / 255 - _MEAN) / _STD
    return normalised.transpose(2, 0, 1)[None]


class PhoneModel:
    version = EMBEDDING_VERSION

    def __init__(self, folder: Path) -> None:
        path = folder / MODEL_FILE
        try:
            content = path.read_bytes()
        except OSError:
            raise ConfigError(f"MODELS_DIR: {MODEL_FILE} is missing, see models/README.md") from None
        if sha256(content).hexdigest() != _MODEL_SHA256:
            raise ConfigError(f"MODELS_DIR: {MODEL_FILE} is not the file used by the app, see models/README.md")
        # Always the processor: the phone has no GPU either, and here a few milliseconds are enough.
        self._session = onnxruntime.InferenceSession(content, providers=["CPUExecutionProvider"])

    def embed(self, image: bytes) -> bytes:
        (embedding,) = self._session.run(["embedding"], {"image": prepare(image)})
        return embedding.astype("<f4").tobytes()
