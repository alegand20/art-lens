"""The neural networks of the node."""

import time
from dataclasses import dataclass
from typing import Protocol

from ..config import Settings
from ..logs import log
from .phone import PhoneModel


class Embedder(Protocol):
    # Two embeddings can be compared only when the version is the same.
    version: str

    def embed(self, image: bytes) -> bytes:
        """`float32` numbers, little-endian. Raises `UnreadableImage`."""


@dataclass(frozen=True)
class Models:
    # Prepares the references for the phone, which recognizes the photo by itself.
    phone: Embedder
    # Recognizes the photos sent to the edge.
    edge: Embedder
    # 1 = processor only, 2 = graphics card. The cloud sorts the nodes with it.
    compute_level: int


def load_models(settings: Settings) -> Models:
    """It takes some seconds. Raises `ConfigError`."""
    start = time.perf_counter()
    phone = PhoneModel(settings.models_dir)
    # Imported here because PyTorch is slow to start and the tests with a fake model do not need it.
    from . import megaloc

    # Another model needs one more line here, one more value for `EDGE_MODEL` and its own thresholds.
    load = {megaloc.VERSION: megaloc.load}[settings.edge_model]
    edge, on_gpu = load(settings.models_dir, settings.device, settings.gpu_min_free_mb)
    log(
        "models_loaded",
        edge_model=edge.version,
        device="gpu" if on_gpu else "cpu",
        duration_ms=round((time.perf_counter() - start) * 1000),
    )
    return Models(phone, edge, compute_level=2 if on_gpu else 1)
