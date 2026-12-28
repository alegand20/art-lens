"""Second look at the most similar artworks: how many points of the photo are found in their images too.

A point counts only if it agrees with the others: all together they must move from the photo to the image
as the points of one flat surface do.
"""

from collections.abc import Sequence
from typing import Literal, Protocol

import cv2
import numpy as np

# Longest side of the pictures, in pixels. Small pictures are not enlarged.
SIDE = 1024
# With fewer points any two pictures seem to agree.
MIN_POINTS = 8

_TOLERANCE_PX = 5.0
_ATTEMPTS = 3000
_CONFIDENCE = 0.999


class DetailCheck(Protocol):
    # Each method has its own threshold: their counts are not comparable.
    method: Literal["lightglue", "sift"]
    # Points can be compared only when the version is the same.
    version: str

    def points(self, image: bytes) -> bytes:
        """The points of a picture, to be saved with the catalogue. Raises `UnreadableImage`."""

    def agreeing(self, photo: bytes, references: Sequence[bytes]) -> list[int]:
        """For every reference, how many points of the photo agree. All the arguments come from `points`."""


def reduce(pixels: np.ndarray) -> np.ndarray:
    """Exactly as in the trials that gave the thresholds: `images.fit` moves some points by a fraction of a pixel."""
    scale = SIDE / max(pixels.shape[:2])
    return pixels if scale >= 1 else cv2.resize(pixels, None, fx=scale, fy=scale, interpolation=cv2.INTER_AREA)


def count_agreeing(photo: np.ndarray, reference: np.ndarray) -> int:
    """Row by row, the position in pixels of the same point in the two pictures."""
    if len(photo) < MIN_POINTS:
        return 0
    # The search tries random groups of points: with a fixed start the same photo has always the same result.
    cv2.setRNGSeed(0)
    try:
        _, agree = cv2.findHomography(
            photo, reference, cv2.USAC_MAGSAC, _TOLERANCE_PX, maxIters=_ATTEMPTS, confidence=_CONFIDENCE
        )
    except cv2.error:  # For example when all the points are on one line.
        return 0
    return 0 if agree is None else int(agree.sum())
