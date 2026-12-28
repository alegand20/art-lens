"""Stands in for the neural network: instant, and different for every image."""

from hashlib import sha256

import numpy as np

from artlens_edge.vision.images import decode


class FakeModel:
    def __init__(self, version: str = "dinov2s-224-v1") -> None:
        self.version = version
        self.calls = 0

    def embed(self, image: bytes) -> bytes:
        self.calls += 1
        decode(image)  # Not readable images must fail as with the real one.
        seed = int.from_bytes(sha256(self.version.encode() + image).digest()[:8])
        numbers = np.random.default_rng(seed).normal(size=384)
        return (numbers / np.linalg.norm(numbers)).astype("<f4").tobytes()
