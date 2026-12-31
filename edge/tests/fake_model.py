"""Stands in for the neural networks: instant, and different for every image."""

from collections.abc import Callable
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


class FakeDetails:
    """No point agrees, except where the test says so."""

    def __init__(self, method: str = "lightglue", version: str = "fake-details") -> None:
        self.method = method
        self.version = version
        self.calls = 0
        # Points that agree with a reference image, by hash of the image.
        self.known: dict[str, int] = {}
        # Hashes of the images compared with the last photo.
        self.compared: list[str] = []

    def points(self, image: bytes) -> bytes:
        self.calls += 1
        decode(image)
        return sha256(image).hexdigest().encode()

    def agreeing(self, photo: bytes, references: list[bytes]) -> list[int]:
        self.compared = [reference.decode() for reference in references]
        return [self.known.get(name, 0) for name in self.compared]


def fake_models(
    phone: FakeModel | None = None,
    compute_level: int = 1,
    details: FakeDetails | None = None,
    release_memory: Callable[[], None] = lambda: None,
) -> Models:
    """Without `details` the recognition uses only the embeddings."""
    return Models(phone or FakeModel(), FakeModel("megaloc-322", 8448), compute_level, details, release_memory)
