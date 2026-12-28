"""Other views of the photo in tests/data, to try the detail check with a result that is known."""

from pathlib import Path

import cv2
import numpy as np

SAMPLE = Path(__file__).parent / "data" / "phone_sample.jpg"


def png(pixels: np.ndarray) -> bytes:
    return cv2.imencode(".png", pixels)[1].tobytes()


def views() -> dict[str, bytes]:
    photo = cv2.imread(str(SAMPLE))
    height, width = photo.shape[:2]
    corners = np.float32([[0, 0], [width, 0], [width, height], [0, height]])
    moved = np.float32([[0.12, 0.05], [0.93, 0.0], [1.0, 0.9], [0.0, 1.0]]) * [width, height]
    from_the_side = cv2.warpPerspective(photo, cv2.getPerspectiveTransform(corners, np.float32(moved)), (width, height))
    turn = cv2.getRotationMatrix2D((width / 2, height / 2), 8, 1.5)
    return {
        "same": png(photo),
        "from the side, darker": png(cv2.convertScaleAbs(from_the_side, alpha=0.7)),
        "a part, turned": png(cv2.warpAffine(photo, turn, (width, height))),
        # The most difficult: most points do not look the same in a mirror.
        "mirrored": png(photo[:, ::-1]),
    }
