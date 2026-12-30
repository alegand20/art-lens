"""Detail check for the nodes without a graphics card: SIFT, a classic method without neural networks."""

from collections.abc import Sequence

import cv2
import numpy as np

from .details import MIN_POINTS, count_agreeing, reduce
from .images import decode

_MAX_POINTS = 2000
# A point is matched only if the second most similar one is clearly worse.
_RATIO = 0.8
# The 128 numbers of SIFT are integers between 0 and 255.
_POINT = np.dtype([("position", "<f4", 2), ("description", "u1", 128)])


class SiftCheck:
    method = "sift"
    version = f"sift-{_MAX_POINTS}"

    def points(self, image: bytes) -> bytes:
        gray = reduce(cv2.cvtColor(decode(image), cv2.COLOR_RGB2GRAY))
        found, descriptions = cv2.SIFT_create(_MAX_POINTS).detectAndCompute(gray, None)
        # Points with the same strength can exceed the maximum.
        points = np.zeros(min(len(found), _MAX_POINTS), _POINT)
        if len(points):
            points["position"] = [point.pt for point in found[:_MAX_POINTS]]
            points["description"] = descriptions[:_MAX_POINTS]
        return points.tobytes()

    def agreeing(self, photo: bytes, references: Sequence[bytes]) -> list[int]:
        photo_positions, photo_descriptions = _read(photo)
        counts = []
        for reference in references:
            positions, descriptions = _read(reference)
            if min(len(photo_positions), len(positions)) < MIN_POINTS:
                counts.append(0)
                continue
            clear, nearest = _match(photo_descriptions, descriptions)
            counts.append(count_agreeing(photo_positions[clear], positions[nearest[clear]]))
        return counts


def _read(points: bytes) -> tuple[np.ndarray, np.ndarray]:
    """Positions, and descriptions of length 1. The square root (RootSIFT) makes the comparison more reliable."""
    table = np.frombuffer(points, _POINT)
    descriptions = table["description"].astype(np.float32)
    total = np.maximum(descriptions.sum(axis=1, keepdims=True), 1e-6)
    return table["position"], np.sqrt(descriptions / total)


def _match(photo: np.ndarray, reference: np.ndarray) -> tuple[np.ndarray, np.ndarray]:
    """For every point of the photo: whether the match is clear, and the most similar point of the reference."""
    similarity = photo @ reference.T
    rows = np.arange(len(photo))
    nearest = similarity.argmax(axis=1)
    first = similarity[rows, nearest]
    similarity[rows, nearest] = -1
    second = similarity.max(axis=1)
    return _distance(first) < _RATIO * _distance(second), nearest


def _distance(similarity: np.ndarray) -> np.ndarray:
    return np.sqrt(np.maximum(2 - 2 * similarity, 0))
