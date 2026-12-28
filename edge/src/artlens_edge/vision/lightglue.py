"""Detail check for the nodes with a graphics card: points of DISK, matched by LightGlue (Lindenberger et al., 2023)."""

import threading
from collections.abc import Sequence
from pathlib import Path
from typing import Literal

import cv2
import numpy as np
import torch
import torch.nn.functional as F
from safetensors.torch import load_file
from transformers import LightGlueConfig, LightGlueForKeypointMatching, SuperPointConfig

from .details import MIN_POINTS, SIDE, count_agreeing, reduce
from .disk_network import DESCRIPTION, Disk
from .images import decode
from .weights import LIGHTGLUE, find

_MAX_POINTS = 1024
# Two points are never closer than this, in pixels.
_WINDOW = 5
# The network halves the picture four times. With only one pixel left it cannot work.
_MULTIPLE, _MIN_SIDE = 16, 32
# Images compared together. More would need more memory.
_GROUP = 24
# `position` is in pixels; `place` is the same on a square of SIDE x SIDE with the picture in the middle.
_POINT = np.dtype([("position", "<f4", 2), ("place", "<f4", 2), ("description", "<f2", DESCRIPTION)])


class LightGlueCheck:
    method = "lightglue"
    version = f"disk-lightglue-{_MAX_POINTS}"

    def __init__(self, network: "_Network", device: Literal["cpu", "cuda"]) -> None:
        self._network = network.eval().to(device)
        self._device = device
        # The preparation of the catalogue and the photos of the users take turns.
        self._turn = threading.Lock()

    @torch.inference_mode()
    def points(self, image: bytes) -> bytes:
        pixels = reduce(decode(image))
        height, width = pixels.shape[:2]
        picture = torch.from_numpy(pixels).permute(2, 0, 1)[None]
        with self._turn:
            picture = F.pad(picture.to(self._device).float() / 255, (0, _missing(width), 0, _missing(height)))
            values = self._network.keypoint_detector(picture)[0, :, :height, :width]
            descriptions, strength = values[:DESCRIPTION], values[DESCRIPTION]
            # A point is stronger than all the pixels around it.
            highest = F.max_pool2d(strength[None], _WINDOW, stride=1, padding=_WINDOW // 2)[0]
            strength = torch.where(strength == highest, strength, 0).flatten()
            best = strength.topk(min(_MAX_POINTS, len(strength)))
            chosen = best.indices[best.values > 0]
            rows, columns = chosen // width, chosen % width
            found = F.normalize(descriptions[:, rows, columns].T, dim=1).cpu().numpy()
            positions = torch.stack([columns, rows], dim=1).cpu().numpy()
        points = np.zeros(len(found), _POINT)
        points["position"] = positions
        points["place"] = (positions - np.array([width / 2, height / 2])) * SIDE / max(height, width) + SIDE / 2
        points["description"] = found
        return points.tobytes()

    def agreeing(self, photo: bytes, references: Sequence[bytes]) -> list[int]:
        points = np.frombuffer(photo, _POINT)
        others = [np.frombuffer(reference, _POINT) for reference in references]
        counts = [0] * len(others)
        # The network cannot compare a picture without points.
        useful = [n for n, other in enumerate(others) if min(len(points), len(other)) >= MIN_POINTS]
        for start in range(0, len(useful), _GROUP):
            group = useful[start : start + _GROUP]
            for n, nearest in zip(group, self._match(points, [others[n] for n in group]), strict=True):
                # The rows added to fill the table are not points.
                matched = (nearest >= 0) & (nearest < len(others[n]))
                counts[n] = count_agreeing(points["position"][matched], others[n]["position"][nearest[matched]])
        return counts

    @torch.inference_mode()
    def _match(self, photo: np.ndarray, group: list[np.ndarray]) -> np.ndarray:
        """One row for every reference: for each point of the photo the same point of the reference, or -1."""
        shape = (len(group), 2, _MAX_POINTS)
        places = np.zeros((*shape, 2), np.float32)
        descriptions = np.zeros((*shape, DESCRIPTION), np.float32)
        # All the tables have the same length: the mask says which rows are real points.
        mask = np.zeros(shape, np.int32)
        for n, reference in enumerate(group):
            for side, points in enumerate((photo, reference)):
                places[n, side, : len(points)] = points["place"]
                descriptions[n, side, : len(points)] = points["description"]
                mask[n, side, : len(points)] = 1
        with self._turn:
            tables = (torch.from_numpy(table).to(self._device) for table in (places, descriptions))
            matches = self._network._match_image_pair(*tables, SIDE, SIDE, mask=torch.from_numpy(mask).to(self._device))
            return matches[0][:, 0, : len(photo)].cpu().numpy()


def load(folder: Path, device: Literal["cpu", "cuda"]) -> LightGlueCheck:
    """Raises `ConfigError` if the weights are not in the folder, `RuntimeError` if the check does not work here."""
    network = _Network()
    network.load_state_dict(load_file(find(LIGHTGLUE, folder)))
    check = LightGlueCheck(network, device)
    # Compared with itself, a picture must agree almost everywhere.
    squares = np.random.default_rng(0).integers(0, 256, (24, 24, 3), np.uint8)
    picture = cv2.resize(squares, (480, 480), interpolation=cv2.INTER_NEAREST)
    points = check.points(cv2.imencode(".png", picture)[1].tobytes())
    total, (agree,) = len(np.frombuffer(points, _POINT)), check.agreeing(points, [points])
    if total < 100 or agree < 0.9 * total:
        raise RuntimeError(f"wrong results, {agree} points of {total} agree in two identical pictures")
    return check


def _missing(length: int) -> int:
    """Pixels to add to a side."""
    return max(_MIN_SIDE - length, -length % _MULTIPLE)


class _Network(LightGlueForKeypointMatching):
    """LightGlue of `transformers`, with DISK in place of its usual detector (SuperPoint)."""

    def __init__(self) -> None:
        # The other values of LightGlue are the usual ones, the same of the weights file.
        super().__init__(LightGlueConfig(keypoint_detector_config=SuperPointConfig(descriptor_decoder_dim=DESCRIPTION)))
        self.keypoint_detector = Disk()

    def _concat_early_stopped_outputs(self, early_stops_indices, *outputs):
        """Put the pairs of a group back in order.

        The easy pairs finish before the others, and `transformers` 5.27.1 returns them in the wrong order.
        `test_lightglue.py` compares a group with the same pairs one at a time.
        """
        order = torch.argsort(torch.stack(early_stops_indices))
        # Rows of different length are filled: -1 means no match, 0 is the value of the scores.
        fill = (-1, 0, -1, 0)
        return tuple(
            torch.nn.utils.rnn.pad_sequence(rows, batch_first=True, padding_value=value)[order]
            for rows, value in zip(outputs, fill, strict=True)
        )
