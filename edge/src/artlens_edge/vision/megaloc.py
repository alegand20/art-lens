"""Embeddings for the recognition on the edge: MegaLoc on 322 x 322 pixels."""

import logging
import threading
from copy import deepcopy
from pathlib import Path
from typing import Literal

import torch
import torch.nn.functional as F
from safetensors.torch import load_file

from ..config import ConfigError
from ..logs import log
from .images import decode
from .megaloc_network import MegaLoc
from .weights import MEGALOC, find

VERSION = "megaloc-322"

_SIDE = 322
_MEAN = torch.tensor([0.485, 0.456, 0.406]).view(1, 3, 1, 1)
_STD = torch.tensor([0.229, 0.224, 0.225]).view(1, 3, 1, 1)


def prepare(image: bytes) -> torch.Tensor:
    """The whole picture as 1 x 3 x 322 x 322, normalised. As for the authors, the proportions are not kept."""
    pixels = torch.from_numpy(decode(image)).permute(2, 0, 1)[None].float() / 255
    size = (_SIDE, _SIDE)
    return F.interpolate((pixels - _MEAN) / _STD, size=size, mode="bilinear", align_corners=False, antialias=True)


class MegaLocModel:
    version = VERSION

    def __init__(self, network: MegaLoc, device: Literal["cpu", "cuda"]) -> None:
        self._network = network.eval().to(device)
        self._device = device
        # The preparation of the catalogue and the photos of the users take turns, one image at a time.
        self._turn = threading.Lock()

    def embed(self, image: bytes) -> bytes:
        """8448 `float32` numbers, little-endian. Raises `UnreadableImage`."""
        return self.run(prepare(image)).numpy().astype("<f4").tobytes()

    @torch.inference_mode()
    def run(self, images: torch.Tensor) -> torch.Tensor:
        with self._turn:
            return self._network(images.to(self._device))[0].float().cpu()


def load(folder: Path, device: Literal["auto", "gpu", "cpu"], gpu_min_free_mb: int) -> tuple[MegaLocModel, bool]:
    """The model, and whether it is on the graphics card. `auto` uses the card only if it really works."""
    # `meta`: no time and memory for initial values, which the file replaces. A missing layer is an error.
    with torch.device("meta"):
        network = MegaLoc()
    network.load_state_dict(load_file(find(MEGALOC, folder)), assign=True)
    model = MegaLocModel(network, "cpu")
    if device == "cpu":
        return model, False
    try:
        return _on_the_gpu(model, network, gpu_min_free_mb), True
    # `RuntimeError` covers the errors of CUDA, also when the memory is not enough.
    except (_NotUsable, RuntimeError) as error:
        reason = str(error).splitlines()[0]
        if device == "gpu":
            raise ConfigError(f"DEVICE: the graphics card cannot be used ({reason})") from None
        log("gpu_not_used", logging.WARNING, reason=reason)
        return model, False


class _NotUsable(Exception):
    pass


def _on_the_gpu(on_cpu: MegaLocModel, network: MegaLoc, min_free_mb: int) -> MegaLocModel:
    """No list of supported cards: the same image must give the same result as on the processor."""
    if not torch.cuda.is_available():
        raise _NotUsable("no NVIDIA graphics card is available")
    free_mb = torch.cuda.mem_get_info()[0] // 2**20
    if free_mb < min_free_mb:
        raise _NotUsable(f"{free_mb} MB of free memory, GPU_MIN_FREE_MB is {min_free_mb}")
    # A copy, so that the model on the processor stays intact if something goes wrong.
    on_gpu = MegaLocModel(deepcopy(network), "cuda")
    image = torch.randn(1, 3, _SIDE, _SIDE, generator=torch.Generator().manual_seed(0))
    similarity = float(on_gpu.run(image) @ on_cpu.run(image))
    # Written this way because a broken card can also give NaN.
    if not similarity > 0.999:
        raise _NotUsable(f"wrong results, similarity {similarity:.4f} with the processor")
    return on_gpu
