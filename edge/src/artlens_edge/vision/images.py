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
    scale = side / max(height, width)
    size = (max(1, int(width * scale + 0.5)), max(1, int(height * scale + 0.5)))
    return cv2.resize(pixels, size, interpolation=cv2.INTER_AREA)


def thumbnail(data: bytes) -> bytes:
    """Small JPEG preview. Small pictures are not enlarged."""
    pixels = decode(data)
    if max(pixels.shape[:2]) > _THUMBNAIL_SIDE:
        pixels = fit(pixels, _THUMBNAIL_SIDE)
    _, jpeg = cv2.imencode(".jpg", cv2.cvtColor(pixels, cv2.COLOR_RGB2BGR), [cv2.IMWRITE_JPEG_QUALITY, 80])
    return jpeg.tobytes()
