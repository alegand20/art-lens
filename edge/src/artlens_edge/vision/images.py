import cv2
import numpy as np

# Longest side of a preview, in pixels.
_THUMBNAIL_SIDE = 320


class UnreadableImage(Exception):
    """The bytes are not a picture."""


def decode(data: bytes) -> np.ndarray:
    """RGB pixels, already turned as the EXIF orientation says."""
    try:
        pixels = cv2.imdecode(np.frombuffer(data, np.uint8), cv2.IMREAD_COLOR_RGB)
    except cv2.error:
        pixels = None
    if pixels is None:
        raise UnreadableImage("the image cannot be read")
    return pixels


def fit(pixels: np.ndarray, side: int) -> np.ndarray:
    """Resize the whole picture so that its longest side is `side`."""
    height, width = pixels.shape[:2]
    size = (scaled(width, side, max(height, width)), scaled(height, side, max(height, width)))
    return cv2.resize(pixels, size, interpolation=cv2.INTER_AREA)


def scaled(length: int, side: int, longest: int) -> int:
    """`length * side / longest` rounded to the nearest integer, at least 1. Exactly half goes up, as in the app.

    Only integers: with decimals some halves become 0.4999 and lose one pixel.
    """
    return max(1, (2 * length * side + longest) // (2 * longest))


def thumbnail(data: bytes) -> bytes:
    """Small JPEG preview. Small pictures are not enlarged."""
    pixels = decode(data)
    if max(pixels.shape[:2]) > _THUMBNAIL_SIDE:
        pixels = fit(pixels, _THUMBNAIL_SIDE)
    _, jpeg = cv2.imencode(".jpg", cv2.cvtColor(pixels, cv2.COLOR_RGB2BGR), [cv2.IMWRITE_JPEG_QUALITY, 80])
    return jpeg.tobytes()
