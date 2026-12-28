"""The model of the edge: preparation of the photo, choice of the hardware, weights file."""

import os
from dataclasses import replace
from hashlib import sha256
from pathlib import Path

import cv2
import numpy as np
import pytest
from fastapi import FastAPI, Response
from mock_server import Server

from artlens_edge.config import ConfigError
from artlens_edge.logs import setup_logs
from artlens_edge.vision import weights
from artlens_edge.vision.images import UnreadableImage
from artlens_edge.vision.weights import MEGALOC

torch = pytest.importorskip("torch")
from artlens_edge.vision import megaloc  # noqa: E402

MODELS = Path(os.environ.get("MODELS_DIR") or "/models")
DATA = Path(__file__).parent / "data"

needs_the_weights = pytest.mark.skipif(not (MODELS / MEGALOC.file).is_file(), reason=f"{MEGALOC.file} is not in models/")
needs_a_gpu = pytest.mark.skipif(not torch.cuda.is_available(), reason="no NVIDIA graphics card")


def png(rgb: np.ndarray) -> bytes:
    return cv2.imencode(".png", rgb[..., ::-1])[1].tobytes()


# --- Preparation of the photo


def test_the_whole_photo_is_kept_and_the_channels_are_red_green_blue():
    photo = np.zeros((400, 800, 3), np.uint8)
    photo[:, :400, 0] = 255  # Left half red, right half blue.
    photo[:, 400:, 2] = 255
    tensor = megaloc.prepare(png(photo))
    assert (tuple(tensor.shape), tensor.dtype) == ((1, 3, 322, 322), torch.float32)
    red = [(1 - 0.485) / 0.229, -0.456 / 0.224, -0.406 / 0.225]
    blue = [-0.485 / 0.229, -0.456 / 0.224, (1 - 0.406) / 0.225]
    for row in (0, 160, 321):
        assert tensor[0, :, row, 0].tolist() == pytest.approx(red, abs=1e-5)
        assert tensor[0, :, row, 321].tolist() == pytest.approx(blue, abs=1e-5)


def test_an_unreadable_photo():
    with pytest.raises(UnreadableImage):
        megaloc.prepare(b"\xff\xd8\xff not a photo")


# --- The real model


@pytest.fixture(scope="module")
def on_cpu():
    model, on_gpu = megaloc.load(MODELS, "cpu", 0)
    assert not on_gpu
    return model


@pytest.fixture(scope="module")
def photo() -> bytes:
    return (DATA / "phone_sample.jpg").read_bytes()


def similarity(a: bytes, b: bytes) -> float:
    a, b = np.frombuffer(a, "<f4"), np.frombuffer(b, "<f4")
    assert a.shape == b.shape == (8448,)
    assert np.linalg.norm(a) == pytest.approx(1, abs=1e-4)
    return float(a @ b)


@needs_the_weights
def test_the_same_embedding_as_in_the_trials(on_cpu, photo):
    """The expected one was computed with the code of the authors: the measured results are valid also here."""
    expected = np.load(DATA / "megaloc_sample.npy").astype("<f4").tobytes()
    assert similarity(on_cpu.embed(photo), expected) > 0.9999


@needs_the_weights
@needs_a_gpu
@pytest.mark.parametrize("device", ["auto", "gpu"])
def test_the_graphics_card_gives_the_same_result(on_cpu, photo, device):
    model, on_gpu = megaloc.load(MODELS, device, 1000)
    assert on_gpu
    assert similarity(model.embed(photo), on_cpu.embed(photo)) > 0.9999


# --- Choice of the hardware, with a card that has problems


class Card:
    """What PyTorch says about the graphics card."""

    def __init__(self, available: bool = True, free_mb: int = 8000) -> None:
        self.is_available = lambda: available
        self.mem_get_info = lambda: (free_mb * 2**20, 12_000 * 2**20)


class Broken(megaloc.MegaLocModel):
    """On the card it fails, or gives wrong numbers."""

    fault: Exception | float = 0.0

    def __init__(self, network, device):
        super().__init__(network, "cpu")
        self._on_card = device == "cuda"

    def run(self, images):
        if not self._on_card:
            return super().run(images)
        if isinstance(self.fault, Exception):
            raise self.fault
        return super().run(images) * self.fault


@pytest.fixture(scope="module")
def layers() -> dict:
    return megaloc.load_file(MODELS / MEGALOC.file)


@needs_the_weights
@pytest.mark.parametrize(
    ("card", "fault", "reason"),
    [
        (Card(available=False), 1.0, "no NVIDIA graphics card"),
        (Card(free_mb=1999), 1.0, "1999 MB of free memory"),
        (Card(), RuntimeError("CUDA error: no kernel image\nlong explanation"), "no kernel image"),
        (Card(), torch.cuda.OutOfMemoryError("CUDA out of memory"), "out of memory"),
        (Card(), 0.9, "wrong results"),
        (Card(), float("nan"), "wrong results"),
    ],
)
def test_a_card_that_does_not_work_is_not_used(monkeypatch, capsys, photo, layers, card, fault, reason):
    setup_logs("rome", "INFO")
    # The file is checked and read once, not twelve times.
    monkeypatch.setattr(megaloc, "find", lambda weights, folder: folder / weights.file)
    monkeypatch.setattr(megaloc, "load_file", lambda path: dict(layers))
    monkeypatch.setattr(torch, "cuda", card)
    monkeypatch.setattr(Broken, "fault", fault)
    monkeypatch.setattr(megaloc, "MegaLocModel", Broken)
    model, on_gpu = megaloc.load(MODELS, "auto", 2000)
    assert not on_gpu
    assert '"event": "gpu_not_used"' in (output := capsys.readouterr().out) and reason in output
    assert len(model.embed(photo)) == 8448 * 4  # The processor works.
    # Who asks for the card must know that it is not used.
    with pytest.raises(ConfigError, match=f"DEVICE: .*{reason}"):
        megaloc.load(MODELS, "gpu", 2000)


# --- The weights file


CONTENT = bytes(range(256)) * 1000
SMALL = weights.Weights("small.safetensors", "", len(CONTENT), sha256(CONTENT).hexdigest())


@pytest.fixture
def source():
    """A site that moves the file to another address, as the real one does."""
    app = FastAPI()
    app.state.content = CONTENT

    @app.get("/moved")
    def moved() -> Response:
        return Response(status_code=302, headers={"Location": "/file"})

    @app.get("/file")
    def file() -> Response:
        return Response(app.state.content)

    server = Server(app)
    yield app, replace(SMALL, url=server.url + "/moved")
    server.stop()


def test_download_of_the_weights(source, tmp_path):
    app, small = source
    with pytest.raises(ConfigError, match="MODELS_DIR: small.safetensors is missing"):
        weights.find(small, tmp_path)
    weights.download(small, tmp_path)
    assert weights.find(small, tmp_path).read_bytes() == CONTENT

    app.state.content = CONTENT[:-1]
    with pytest.raises(ConfigError, match="hash"):
        weights.download(small, tmp_path)
    # The good file is still there, and nothing else.
    assert [path.name for path in tmp_path.iterdir()] == [small.file]
    weights.find(small, tmp_path)


def test_a_different_weights_file_is_refused(tmp_path):
    (tmp_path / SMALL.file).write_bytes(CONTENT[::-1])
    with pytest.raises(ConfigError, match="not the expected file"):
        weights.find(SMALL, tmp_path)


def test_the_command_that_downloads_the_weights(source, tmp_path, monkeypatch, capsys):
    app, small = source
    monkeypatch.setattr(weights, "MEGALOC", small)
    assert weights.main(tmp_path) == 0
    app.state.content = b""  # The second time nothing is downloaded.
    assert weights.main(tmp_path) == 0
    (tmp_path / small.file).unlink()
    assert weights.main(tmp_path) == 1
    assert "hash" in capsys.readouterr().err
