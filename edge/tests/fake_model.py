"""Stands in for the neural networks: instant, and different for every image."""

from hashlib import sha256

import numpy as np

from artlens_edge.vision.images import decode
from artlens_edge.vision.models import Models


class FakeModel:
    def __init__(self, version: str = "dinov2s-224-v1", size: int = 384) -> None:
        self.version = version
        self.size = size
        self.calls = 0
        # Embeddings chosen by the test for some images, instead of the random ones.
        self.known: dict[bytes, np.ndarray] = {}

    def embed(self, image: bytes) -> bytes:
        self.calls += 1
        decode(image)  # Not readable images must fail as with the real one.
        if image in self.known:
            return self.known[image].astype("<f4").tobytes()
        seed = int.from_bytes(sha256(self.version.encode() + image).digest()[:8])
        numbers = np.random.default_rng(seed).normal(size=self.size)
        return (numbers / np.linalg.norm(numbers)).astype("<f4").tobytes()


def fake_models(phone: FakeModel | None = None, compute_level: int = 1) -> Models:
    return Models(phone or FakeModel(), FakeModel("megaloc-322", 8448), compute_level)
