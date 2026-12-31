"""The neural networks of the node."""

import logging
import time
from collections.abc import Callable
from dataclasses import dataclass
from typing import Protocol

from ..config import ConfigError, Settings
from ..logs import log
from .details import DetailCheck
from .phone import PhoneModel
from .sift import SiftCheck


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
    # Second look at the artworks proposed by `edge`. None: switched off.
    details: DetailCheck | None = None
    # Gives back the memory of the graphics card that is not in use. The next image is slower.
    release_memory: Callable[[], None] = lambda: None


def load_models(settings: Settings) -> Models:
    """It takes some seconds. Raises `ConfigError`."""
    start = time.perf_counter()
    phone = PhoneModel(settings.models_dir)
    # Imported here because PyTorch is slow to start and the tests with a fake model do not need it.
    import torch

    from . import megaloc

    # Another model needs one more line here, one more value for `EDGE_MODEL` and its own thresholds.
    load = {megaloc.VERSION: megaloc.load}[settings.edge_model]
    edge, on_gpu = load(settings.models_dir, settings.device, settings.gpu_min_free_mb)
    details = _load_details(settings, on_gpu)
    log(
        "models_loaded",
        edge_model=edge.version,
        details=details.version if details else None,
        device="gpu" if on_gpu else "cpu",
        duration_ms=round((time.perf_counter() - start) * 1000),
    )
    # On the processor `empty_cache` does nothing.
    return Models(phone, edge, 2 if on_gpu else 1, details, release_memory=torch.cuda.empty_cache)


def _load_details(settings: Settings, on_gpu: bool) -> DetailCheck | None:
    if settings.details == "off":
        return None
    if settings.details == "lightglue" or (settings.details == "auto" and on_gpu):
        try:
            from . import lightglue

            return lightglue.load(settings.models_dir, "cuda" if on_gpu else "cpu")
        except ImportError:
            raise ConfigError("DETAILS: LightGlue is only in the image for NVIDIA cards, use auto or sift") from None
        # Also the errors of CUDA, for example when the memory is not enough.
        except RuntimeError as error:
            reason = str(error).splitlines()[0]
            if settings.details == "lightglue":
                raise ConfigError(f"DETAILS: LightGlue cannot be used ({reason})") from None
            log("lightglue_not_used", logging.WARNING, reason=reason)
    return SiftCheck()
