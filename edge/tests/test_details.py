"""The second look at the most similar artworks: score, threshold, saved points. SIFT is real, LightGlue is fake.

See test_lightglue.py for the real one.
"""

import json
import sqlite3
from contextlib import closing
from pathlib import Path

import cv2
import numpy as np
import pytest
from fake_model import FakeDetails, FakeModel, fake_models
from pictures import png, views
from test_recognize import ARENA, FOUNTAIN, TEMPLE, found, look_like, metadata, post  # noqa: F401

from artlens_edge.api.app import create_app
from artlens_edge.catalog.store import CatalogStore
from artlens_edge.config import ConfigError, load_settings
from artlens_edge.logs import setup_logs
from artlens_edge.vision import models
from artlens_edge.vision.details import count_agreeing
from artlens_edge.vision.images import UnreadableImage
from artlens_edge.vision.sift import SiftCheck

DATA = Path(__file__).parent / "data"


@pytest.fixture
def details() -> FakeDetails:
    return FakeDetails()


@pytest.fixture
def app(env, details):
    return create_app(load_settings(env), fake_models(details=details))


@pytest.fixture
def agree(app, details):
    """Choose how many points agree with every image of the catalogue."""

    def choose(**points: int) -> None:
        references = app.state.node.catalog.current.references()
        hashes = {reference.image_id.replace("-", "_"): reference.sha256 for reference in references}
        details.known = {hashes[name]: number for name, number in points.items()}

    return choose


@pytest.fixture
def change(app, env):
    def apply(**settings: str) -> None:
        app.state.node.recognizer._settings = load_settings(env | settings)

    return apply


# --- Score and threshold. The similarity 0.3 is worth (0.3 - 0.0463) / 0.0425 = 5.97


def test_the_points_that_agree_raise_the_score(look_like, agree, post):  # noqa: F811
    look_like(arena_01=0.3)
    agree(arena_01=31)  # 5.97 + log2(32) = 10.97, less than 11.6.
    assert found(post()) is None
    agree(arena_01=63)  # 5.97 + log2(64) = 11.97.
    assert found(post()) == ARENA


def test_each_method_has_its_threshold(look_like, agree, post, details, change):  # noqa: F811
    look_like(arena_01=0.3)
    agree(arena_01=31)
    details.method = "sift"
    assert found(post()) == ARENA  # 10.97 is more than 10.3.
    change(MIN_SCORE_SIFT="11")
    assert found(post()) is None
    details.method = "lightglue"
    change(MIN_SCORE_LIGHTGLUE="10.9")
    assert found(post()) == ARENA


def test_the_weight_of_the_points(look_like, agree, post, change):  # noqa: F811
    look_like(arena_01=0.3)
    agree(arena_01=31)
    change(DETAILS_WEIGHT="1.2")  # 5.97 + 1.2 * 5 = 11.97.
    assert found(post()) == ARENA


def test_the_details_can_change_the_winner(look_like, agree, post):  # noqa: F811
    look_like(arena_01=0.5, temple_01=0.45)
    agree(arena_01=7, arena_02=3, temple_02=511)  # The best image of each artwork counts, not the sum.
    assert found(post()) == TEMPLE


def test_only_the_most_similar_artworks_are_checked(look_like, agree, post, details, change):  # noqa: F811
    look_like(arena_01=0.6, fountain_01=0.5, temple_01=0.4)
    agree(temple_01=1000)
    change(DETAILS_ARTWORKS="2")
    assert found(post()) == ARENA
    assert len(details.compared) == 4  # Two images for each of the two artworks.
    change(DETAILS_ARTWORKS="3")
    assert found(post()) == TEMPLE


def test_the_excluded_artworks_leave_their_place_to_others(look_like, agree, post, change):  # noqa: F811
    look_like(arena_01=0.6, fountain_01=0.5, temple_01=0.4)
    agree(arena_01=1000, temple_01=1000, fountain_01=7)
    change(DETAILS_ARTWORKS="2")
    assert found(post(metadata(excluded_ids=[ARENA]))) == TEMPLE
    assert found(post(metadata(excluded_ids=[ARENA, TEMPLE]))) == FOUNTAIN


def test_nothing_to_check(post, details):  # noqa: F811
    assert found(post()) is None
    assert details.calls == 0


def test_the_points_of_a_removed_image_are_not_needed(app, look_like, agree, post, details):  # noqa: F811
    """The catalogue can change while a photo is analysed."""
    look_like(arena_01=0.6, temple_01=0.5)
    agree(arena_01=1000, temple_01=1000)
    first = next(app.state.node.catalog.current.references())
    with closing(sqlite3.connect(app.state.node.catalog._database)) as db, db:
        db.execute("DELETE FROM embeddings WHERE version = ? AND sha256 = ?", (details.version, first.sha256))
    assert found(post()) == TEMPLE


def test_the_log_shows_how_the_score_was_made(look_like, agree, post, capsys):  # noqa: F811
    setup_logs("rome", "INFO")
    look_like(arena_01=0.3)
    agree(arena_01=63)
    post()
    line = next(json.loads(line) for line in capsys.readouterr().out.splitlines() if '"recognition"' in line)
    assert line["details"] == "fake-details" and line["details_ms"] >= 0
    best = {"artwork_id": ARENA, "name": "Sample arena (Rome)", "similarity": 0.3, "points": 63, "score": 11.97}
    assert line["best"][0] == best


# --- The points saved with the catalogue


def test_the_points_are_computed_once(app, env, fill, cards, details):
    fill(cards)
    assert details.calls == 6
    settings = load_settings(env)

    def restart(new: FakeDetails | None) -> tuple[FakeModel, CatalogStore]:
        fakes = fake_models(details=new)
        return fakes.edge, CatalogStore(settings.data_dir, settings.node_id, settings.cloud_url, fakes)

    same = FakeDetails()
    restart(same)
    assert same.calls == 0
    # With another method only the points are computed again, from the images on disk.
    other = FakeDetails("sift", "other-details")
    edge, store = restart(other)
    assert (other.calls, edge.calls) == (6, 0)
    names = [reference.sha256 for reference in store.current.references()]
    assert store.points(names) == {name: name.encode() for name in names}
    # Those of the old method are deleted with the next version of the catalogue.
    store.activate(store.prepare(2, store.current.artworks))
    with closing(sqlite3.connect(store._database)) as db:
        versions = {version for (version,) in db.execute("SELECT version FROM embeddings")}
    assert versions == {"dinov2s-224-v1", "megaloc-322", "other-details"}


# --- Choice of the method


@pytest.fixture
def choose(env, monkeypatch):
    lightglue = pytest.importorskip("artlens_edge.vision.lightglue")

    def run(details: str, on_gpu: bool, result: object = "LightGlue"):
        def load(folder, device):
            if isinstance(result, Exception):
                raise result
            return result, device

        monkeypatch.setattr(lightglue, "load", load)
        return models._load_details(load_settings(env | {"DETAILS": details}), on_gpu)

    return run


def test_the_method_follows_the_hardware(choose):
    assert choose("auto", on_gpu=True) == ("LightGlue", "cuda")
    assert isinstance(choose("auto", on_gpu=False), SiftCheck)
    assert choose("lightglue", on_gpu=False) == ("LightGlue", "cpu")
    assert isinstance(choose("sift", on_gpu=True), SiftCheck)
    assert choose("off", on_gpu=True) is None


def test_if_lightglue_does_not_work_there_is_sift(choose, capsys):
    setup_logs("rome", "INFO")
    error = RuntimeError("CUDA out of memory\nlong explanation")
    assert isinstance(choose("auto", True, error), SiftCheck)
    output = capsys.readouterr().out
    assert '"event": "lightglue_not_used"' in output and "out of memory" in output
    with pytest.raises(ConfigError, match="DETAILS: .*out of memory"):
        choose("lightglue", True, error)


def test_missing_weights_are_an_error_also_with_auto(choose):
    with pytest.raises(ConfigError, match="is missing"):
        choose("auto", True, ConfigError("MODELS_DIR: the file is missing"))


# --- The points that agree


def test_only_the_points_with_the_same_arrangement_count():
    random = np.random.default_rng(0)
    photo = random.uniform(0, 1000, (100, 2)).astype(np.float32)
    turn = np.array([[0.8, -0.6], [0.6, 0.8]], np.float32)
    reference = photo @ turn + 50
    assert count_agreeing(photo, reference) == 100
    reference[60:] = random.uniform(0, 1000, (40, 2))
    assert 60 <= count_agreeing(photo, reference) <= 65
    assert count_agreeing(photo, random.permutation(reference)) < 12
    assert count_agreeing(photo[:7], reference[:7]) == 0
    assert count_agreeing(np.zeros((20, 2), np.float32), np.zeros((20, 2), np.float32)) < 21  # No error.


def test_sift_finds_the_same_places_from_another_side():
    """Expected values computed with the program of the trials."""
    sift = SiftCheck()
    points = {name: sift.points(picture) for name, picture in views().items()}
    counts = sift.agreeing(points["same"], list(points.values()))
    expected = json.loads((DATA / "details_sample.json").read_text(encoding="utf-8"))["sift"]
    print(dict(zip(points, counts, strict=True)), expected)
    for name, count in zip(points, counts, strict=True):
        assert count == pytest.approx(expected[name], rel=0.03, abs=3), name
    assert counts == sift.agreeing(points["same"], list(points.values()))


@pytest.mark.parametrize("shape", [(1, 1, 3), (20, 900, 3), (600, 600, 3)])
def test_sift_with_pictures_without_points(shape):
    sift = SiftCheck()
    flat = sift.points(png(np.full(shape, 128, np.uint8)))
    assert flat == b""
    normal = sift.points(views()["same"])
    assert sift.agreeing(flat, [normal, flat]) == [0, 0]
    assert sift.agreeing(normal, [flat]) == [0]
    assert sift.agreeing(normal, []) == []


def test_sift_reduces_big_pictures_and_reads_only_pictures():
    big = cv2.resize(cv2.imdecode(np.frombuffer(views()["same"], np.uint8), cv2.IMREAD_COLOR), (3000, 2000))
    sift = SiftCheck()
    points = np.frombuffer(sift.points(png(big)), np.dtype([("position", "<f4", 2), ("description", "u1", 128)]))
    assert 0 < len(points) <= 2000
    assert points["position"].max() <= 1024
    with pytest.raises(UnreadableImage):
        sift.points(b"not a picture")
