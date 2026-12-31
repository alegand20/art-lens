"""The real DISK and LightGlue: same results as in the trials, on the processor and on the graphics card."""

import json
import os
from pathlib import Path

import cv2
import numpy as np
import pytest
from pictures import SAMPLE, png, views

from artlens_edge.config import load_settings
from artlens_edge.vision.models import load_models
from artlens_edge.vision.weights import LIGHTGLUE, MEGALOC

torch = pytest.importorskip("torch")
from artlens_edge.vision import lightglue  # noqa: E402

MODELS = Path(os.environ.get("MODELS_DIR") or "/models")
DATA = Path(__file__).parent / "data"

pytestmark = pytest.mark.skipif(
    not (MODELS / LIGHTGLUE.file).is_file(), reason=f"{LIGHTGLUE.file} is not in models/"
)
no_gpu = pytest.mark.skipif(not torch.cuda.is_available(), reason="no NVIDIA graphics card")


@pytest.fixture(scope="module", params=["cpu", pytest.param("cuda", marks=no_gpu)])
def check(request):
    return lightglue.load(MODELS, request.param)


@pytest.fixture(scope="module")
def points(check) -> dict[str, bytes]:
    return {name: check.points(picture) for name, picture in views().items()}


def test_the_same_points_agree_as_in_the_trials(check, points):
    """Expected values computed with the program of the trials."""
    counts = dict(zip(points, check.agreeing(points["same"], list(points.values())), strict=True))
    expected = json.loads((DATA / "details_sample.json").read_text(encoding="utf-8"))["lightglue"]
    print(counts, expected)
    for name, count in counts.items():
        assert count == pytest.approx(expected[name], rel=0.03, abs=3), name


def test_a_group_gives_the_same_results_as_one_pair_at_a_time(check, points):
    """`transformers` 5.27.1 mixes up the pairs of a group when some are easier than others."""
    group = [points[name] for name in ("mirrored", "same", "from the side, darker", "mirrored", "a part, turned")]
    together = check.agreeing(points["same"], group)
    alone = [check.agreeing(points["same"], [reference])[0] for reference in group]
    print(together, alone)
    assert together == pytest.approx(alone, rel=0.03, abs=3)
    assert together[1] > 5 * together[0]


def test_more_references_than_one_group(check, points, monkeypatch):
    references = [points["same"], points["mirrored"], points["same"]]
    expected = check.agreeing(points["same"], references)
    monkeypatch.setattr(lightglue, "_GROUP", 2)
    assert check.agreeing(points["same"], references) == pytest.approx(expected, rel=0.03, abs=3)


@pytest.mark.parametrize("shape", [(1, 1, 3), (17, 300, 3), (300, 200, 3)])
def test_pictures_with_few_points(check, points, shape):
    flat = check.points(png(np.full(shape, 128, np.uint8)))
    counts = check.agreeing(points["same"], [flat, points["same"]])
    assert counts[0] < 20 < counts[1]
    assert check.agreeing(flat, [points["same"]])[0] < 20
    assert check.agreeing(points["same"], []) == []


@no_gpu
@pytest.mark.skipif(not (MODELS / MEGALOC.file).is_file(), reason=f"{MEGALOC.file} is not in models/")
def test_the_memory_of_the_card_is_given_back(env):
    """Pictures of many sizes, as in the catalogue: without `release_memory` the memory grows with each of them."""
    models = load_models(load_settings(env | {"MODELS_DIR": str(MODELS), "DEVICE": "gpu", "DETAILS": "lightglue"}))
    photo = cv2.imread(str(SAMPLE))
    pictures = [png(cv2.resize(photo, (1024, side))) for side in range(600, 1000, 80)]

    def work(after_each) -> int:
        models.release_memory()
        torch.cuda.reset_peak_memory_stats()
        for picture in pictures:
            models.details.points(picture)
            after_each()
        return torch.cuda.max_memory_reserved()

    kept, released = work(lambda: None), work(models.release_memory)
    print(kept, released, torch.cuda.memory_reserved())
    assert released < 0.8 * kept
    # Only the networks are left.
    assert torch.cuda.memory_reserved() < 0.4 * released
