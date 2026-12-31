"""Registration, synchronization and local catalogue, against the mock cloud on a real port."""

import asyncio
import json
import re
import sqlite3
from contextlib import closing
from hashlib import sha256
from pathlib import Path
from types import SimpleNamespace

import pytest
from contract import check_schema
from fake_model import FakeModel, fake_models
from fastapi.testclient import TestClient
from mock_server import SAMPLE, MockServer, wait_until

from artlens_edge.api.app import create_app
from artlens_edge.catalog.store import Catalog, CatalogStore
from artlens_edge.catalog.sync import Synchronizer
from artlens_edge.cloud import CloudClient, CloudError
from artlens_edge.config import load_settings
from artlens_edge.itineraries.store import ItineraryStore
from artlens_edge.itineraries.sync import ItinerarySynchronizer
from artlens_edge.logs import setup_logs

pytestmark = pytest.mark.anyio

ARENA, FOUNTAIN, TEMPLE = (f"art:{str(n) * 8}-{str(n) * 4}-4{str(n) * 3}-8{str(n) * 3}-{str(n) * 12}" for n in (1, 2, 3))
ROME = [ARENA, FOUNTAIN, TEMPLE]
IMAGES = ["arena-01", "arena-02", "fountain-01", "fountain-02", "temple-01", "temple-02"]


@pytest.fixture
def anyio_backend() -> str:
    return "asyncio"


@pytest.fixture
def server():
    server = MockServer()
    yield server
    server.stop()


@pytest.fixture
def mock(server):
    return server.cloud


class Node:
    """A node without its web server. `restart` keeps only what is on disk."""

    def __init__(self, env: dict[str, str], interval_s: float = 30) -> None:
        self.settings = load_settings(env)
        self._interval_s = interval_s
        self._client: CloudClient | None = None
        self.models = fake_models()

    async def restart(self) -> None:
        await self.stop()
        self._client = CloudClient(self.settings)
        place = self.settings.data_dir, self.settings.node_id, self.settings.cloud_url
        self.store = CatalogStore(*place, self.models)
        self.itineraries = ItineraryStore(*place)
        itineraries = ItinerarySynchronizer(self._client, self.itineraries)
        self.synchronizer = Synchronizer(
            self._client, self.store, itineraries, self._interval_s, self.models.compute_level
        )

    async def stop(self) -> None:
        if self._client:
            await self._client.close()

    async def sync(self) -> None:
        await self.synchronizer.sync_once()

    @property
    def version(self) -> int | None:
        return self.store.current.version

    @property
    def artworks(self) -> list[str]:
        return [artwork.artwork_id for artwork in self.store.current.artworks]

    @property
    def calls(self) -> tuple[int, int]:
        """How many images each model has seen: the one for the phone and the one of the edge."""
        return self.models.phone.calls, self.models.edge.calls

    def files(self) -> list[Path]:
        return sorted((self.settings.data_dir / "images").iterdir())

    def saved_embeddings(self) -> dict[tuple[str, str], bytes]:
        with closing(sqlite3.connect(self.settings.data_dir / "catalog.db")) as db:
            rows = db.execute("SELECT version, sha256, embedding FROM embeddings")
            return {(version, name): embedding for version, name, embedding in rows}

    def check_files(self) -> None:
        """On disk there are exactly the images and the embeddings of the catalogue, with the right content."""
        hashes = {reference.sha256 for reference in self.store.current.references()}
        assert {path.name for path in self.files()} == {f"{name}.jpg" for name in hashes}
        assert all(sha256(path.read_bytes()).hexdigest() == path.stem for path in self.files())
        phone, edge = (
            {path.stem: FakeModel(model.version, model.size).embed(path.read_bytes()) for path in self.files()}
            for model in (self.models.phone, self.models.edge)
        )
        assert self.saved_embeddings() == {
            (model.version, name): embedding
            for model, embeddings in ((self.models.phone, phone), (self.models.edge, edge))
            for name, embedding in embeddings.items()
        }
        catalog = self.store.current
        assert catalog.phone_embeddings == phone
        # One row for every image, next to the artwork it belongs to.
        rows = [(owner, row.tobytes()) for owner, row in zip(catalog.edge_owners, catalog.edge_embeddings, strict=True)]
        assert rows == [
            (n, edge[reference.sha256]) for n, artwork in enumerate(catalog.artworks) for reference in artwork.references
        ]


@pytest.fixture
async def node(env, server):
    node = Node(env | {"CLOUD_URL": server.url})
    await node.restart()
    yield node
    await node.stop()


async def test_a_new_node_registers_and_gets_the_artworks_of_its_area(node, mock):
    assert (node.version, node.artworks) == (None, [])
    await node.sync()
    registration = mock.nodes["rome"].registration.model_dump()
    check_schema("NodeRegistration", registration)
    assert registration == {
        "center": {"lat": 41.8902, "lon": 12.4922}, "radius_m": 10000,
        "base_url": "https://edge-rome.example.org", "compute_level": 1,
    }  # fmt: skip
    assert (node.version, node.artworks) == (1, ROME)
    assert sorted(mock.sent_images) == IMAGES
    node.check_files()


async def test_the_cards_are_not_changed_on_the_way(node, mock):
    mock.artworks[ARENA]["period"] = {"from": 70, "to": 80}  # Optional detail, unknown to the edge.
    await node.sync()
    await node.restart()
    received = [json.loads(artwork.model_dump_json()) for artwork in node.store.current.artworks]
    assert received == mock.nodes["rome"].cards
    for card in received:
        check_schema("ReplicatedArtwork", card)


async def test_an_empty_node_is_filled_when_the_artworks_arrive(node, mock):
    mock.hidden.update(ROME)
    await node.sync()
    assert (node.version, node.artworks) == (0, [])
    await node.sync()
    mock.hidden.clear()
    await node.sync()
    assert (node.version, node.artworks) == (1, ROME)
    node.check_files()


async def test_unchanged_deletes_nothing(node, mock):
    await node.sync()
    await node.sync()
    assert mock.nodes["rome"].applied_version == 1
    assert (node.version, node.artworks) == (1, ROME)
    assert len(mock.sent_images) == len(IMAGES)
    node.check_files()


async def test_a_removed_artwork_disappears_with_its_images(node, mock):
    await node.sync()
    mock.hidden.add(ARENA)
    await node.sync()
    assert (node.version, node.artworks) == (2, [FOUNTAIN, TEMPLE])
    assert len(node.files()) == 4
    node.check_files()
    # Also after a restart, and also when it was the last one.
    await node.restart()
    assert node.artworks == [FOUNTAIN, TEMPLE]
    mock.hidden.update(ROME)
    await node.sync()
    assert (node.version, node.artworks, node.files()) == (3, [], [])
    node.check_files()


async def test_only_new_or_changed_images_are_downloaded(node, mock):
    mock.hidden.add(TEMPLE)
    await node.sync()
    mock.sent_images.clear()
    mock.hidden.clear()
    mock.replace_image("arena-02", (SAMPLE / "tower-01.jpg").read_bytes())
    mock.artworks[FOUNTAIN]["description"] = "New description"
    await node.sync()
    assert sorted(mock.sent_images) == ["arena-02", "temple-01", "temple-02"]
    assert node.store.current.artworks[1].description == "New description"
    node.check_files()


@pytest.mark.parametrize(
    ("fault", "reason"),
    [
        ({"interrupted_images": True}, "RemoteProtocolError"),
        ({"corrupt_images": True}, "hash is wrong"),
        ({"asset_status": 503}, "answered 503"),
        ({"asset_status": 404}, "answered 404"),
    ],
)
async def test_a_failed_download_keeps_the_previous_version(node, mock, fault, reason):
    mock.hidden.add(TEMPLE)
    await node.sync()
    before = node.store.current

    mock.hidden = {ARENA}  # One artwork leaves, one arrives, but its images cannot be downloaded.
    mock.faults = type(mock.faults)(**fault)
    with pytest.raises(CloudError, match=reason):
        await node.sync()
    assert node.store.current is before
    assert all(node.store.image_path(reference.sha256).is_file() for reference in before.references())
    await node.restart()
    assert (node.version, node.artworks) == (1, [ARENA, FOUNTAIN])

    mock.faults = type(mock.faults)()
    await node.sync()
    assert (node.version, node.artworks) == (2, [FOUNTAIN, TEMPLE])
    node.check_files()


async def test_a_new_attempt_continues_from_the_images_already_downloaded(node, mock):
    broken = mock.images.pop("temple-02")
    with pytest.raises(CloudError, match="answered 404"):
        await node.sync()
    assert (node.version, node.artworks) == (None, [])
    mock.images["temple-02"] = broken
    mock.sent_images.clear()
    await node.sync()
    assert mock.sent_images == ["temple-02"]
    assert node.artworks == ROME
    node.check_files()


async def test_restart_without_cloud_uses_the_local_catalogue(node, server, mock):
    await node.sync()
    before = node.store.current
    server.stop()
    await node.restart()
    assert node.store.current == before
    with pytest.raises(CloudError, match="ConnectError"):
        await node.sync()
    assert node.store.current == before
    node.check_files()

    server.start()
    mock.sent_images.clear()
    await node.sync()
    assert mock.nodes["rome"].applied_version == 1
    assert mock.sent_images == []


async def test_a_forgotten_node_registers_again_and_asks_for_everything(node, mock):
    await node.sync()
    # The cloud restarts from zero with other artworks: its version 1 is not the one of the node.
    mock.nodes.clear()
    mock.hidden.add(ARENA)
    mock.faults = type(mock.faults)(asset_status=503)
    mock.replace_image("temple-01", (SAMPLE / "tower-02.jpg").read_bytes())
    with pytest.raises(CloudError):
        await node.sync()
    # The full request is repeated until it succeeds, also if the first attempt fails.
    mock.faults = type(mock.faults)()
    await node.sync()
    assert mock.nodes["rome"].applied_version is None
    assert (node.version, node.artworks) == (1, [FOUNTAIN, TEMPLE])
    node.check_files()
    await node.sync()
    assert mock.nodes["rome"].applied_version == 1


@pytest.mark.parametrize("change", [{"NODE_ID": "paris"}, {"CLOUD_URL": "https://other.example.org"}])
async def test_the_catalogue_of_another_node_or_cloud_is_not_used(node, env, change):
    await node.sync()
    other = Node(env | {"CLOUD_URL": node.settings.cloud_url} | change)
    await other.restart()
    assert (other.version, other.artworks) == (None, [])
    await other.stop()


async def test_a_missing_file_is_downloaded_again(node, mock):
    await node.sync()
    node.files()[0].unlink()
    await node.restart()
    assert node.version is None
    mock.sent_images.clear()
    await node.sync()
    assert len(mock.sent_images) == 1
    assert node.artworks == ROME
    node.check_files()


async def test_only_the_missing_embeddings_are_computed(node, mock):
    mock.hidden.add(TEMPLE)
    await node.sync()
    assert node.calls == (4, 4)
    mock.hidden.clear()
    await node.sync()
    assert node.calls == (6, 6)
    await node.restart()
    assert (node.calls, node.version) == ((6, 6), 2)
    node.check_files()


async def test_the_memory_is_released_after_every_result(node, server):
    released = []
    node.models = fake_models(release_memory=lambda: released.append(node.calls))
    await node.restart()
    await node.sync()
    # Six images: first the model for the phone, then the one of the edge.
    assert released == [(n - n // 2, n // 2) for n in range(1, 13)]
    # Nothing to compute, nothing to release.
    await node.restart()
    assert len(released) == 12


async def test_an_interrupted_preparation_continues_from_where_it_was(node, mock, monkeypatch):
    original = FakeModel.embed

    def stop_at_the_fourth(self, image):
        if self.calls == 3:
            raise RuntimeError("switched off")
        return original(self, image)

    monkeypatch.setattr(FakeModel, "embed", stop_at_the_fourth)
    with pytest.raises(RuntimeError, match="switched off"):
        await node.sync()
    assert (node.version, len(node.saved_embeddings())) == (None, 6)  # Three images, two models.
    monkeypatch.undo()
    await node.restart()
    await node.sync()
    assert (node.calls, node.artworks) == ((6, 6), ROME)
    node.check_files()


async def test_with_a_new_recipe_all_the_embeddings_are_computed_again(node, server):
    await node.sync()
    before = node.store.current.phone_embeddings
    server.stop()  # The images on disk are enough.
    node.models = fake_models(FakeModel("another-recipe"))
    await node.restart()
    # Only the model that has changed works again.
    assert (node.calls, node.version, node.artworks) == ((6, 0), 1, ROME)
    after = node.store.current.phone_embeddings
    assert before.keys() == after.keys() and not set(before.values()) & set(after.values())
    await node.restart()
    assert node.calls == (6, 0)
    server.start()


async def test_an_image_that_cannot_be_read_is_refused(node, mock):
    mock.hidden.add(TEMPLE)
    await node.sync()
    before = node.store.current
    mock.hidden.clear()
    mock.replace_image("temple-02", b"right hash, but not an image")
    with pytest.raises(CloudError, match="temple-02: the image cannot be read"):
        await node.sync()
    assert node.store.current is before
    mock.replace_image("temple-02", (SAMPLE / "tower-01.jpg").read_bytes())
    await node.sync()
    assert node.artworks == ROME
    node.check_files()


async def test_the_activation_is_all_or_nothing(node, mock):
    mock.hidden.add(TEMPLE)
    await node.sync()
    before = node.store.current
    with closing(sqlite3.connect(node.settings.data_dir / "catalog.db")) as db, db:
        db.execute(
            "CREATE TRIGGER broken BEFORE INSERT ON artworks WHEN NEW.position = 1 BEGIN SELECT RAISE(ABORT, 'disk'); END"
        )
    mock.hidden.clear()
    with pytest.raises(sqlite3.Error):
        await node.sync()
    assert node.store.current is before
    await node.restart()
    assert node.store.current == before


def bad_card(change):
    def apply(answer):
        change(answer["artworks"][0])

    return apply


@pytest.mark.parametrize(
    ("change", "reason"),
    [
        (lambda answer: answer.update(node_id="paris"), "for another node"),
        (lambda answer: answer.update(unchanged=True, artworks=[]), "unchanged"),
        (lambda answer: answer["artworks"].append(answer["artworks"][0]), "same artwork_id"),
        (lambda answer: answer["artworks"][1].update(references=answer["artworks"][0]["references"]), "same image_id"),
        (bad_card(lambda card: card.update(verification_status="hidden")), "verification_status"),
        (bad_card(lambda card: card.update(location=None)), "location"),
        (bad_card(lambda card: card.update(references=[])), "references"),
        (bad_card(lambda card: card.update(artwork_id="wd:Q-arena")), "artwork_id"),
        (bad_card(lambda card: card["references"][0].update(sha256="../" * 21 + "a")), "sha256"),
        (bad_card(lambda card: card["references"][0].update(asset_path="https://evil.example.org/a")), "asset_path"),
    ],
)
async def test_an_invalid_catalogue_is_refused(node, mock, monkeypatch, change, reason):
    await node.sync()
    before = node.store.current
    original = type(mock).sync

    def altered(self, node_id, applied_version):
        answer = json.loads(json.dumps(original(self, node_id, None)))
        change(answer)
        return answer | {"catalog_version": 9}

    monkeypatch.setattr(type(mock), "sync", altered)
    with pytest.raises(CloudError, match=reason):
        await node.sync()
    assert node.store.current is before
    node.check_files()


# --- The whole service, with its background task


def events(capsys) -> list[dict]:
    return [json.loads(line) for line in capsys.readouterr().out.splitlines()]


def test_the_service_starts_without_cloud_and_recovers_alone(env, server, monkeypatch, capsys):
    setup_logs("rome", "INFO")
    attempts, register = [], CloudClient.register

    async def counted(*arguments):
        attempts.append(1)
        await register(*arguments)

    monkeypatch.setattr(CloudClient, "register", counted)
    server.stop()
    app = create_app(load_settings(env | {"CLOUD_URL": server.url, "SYNC_INTERVAL_S": "0.05"}), fake_models())
    with TestClient(app) as client:
        wait_until(lambda: len(attempts) >= 3)
        assert client.get("/v1/health").status_code == 200
        assert app.state.node.catalog.current == Catalog()
        server.start()
        wait_until(lambda: app.state.node.catalog.current.version == 1)
        server.cloud.hidden.add(ARENA)
        wait_until(lambda: app.state.node.catalog.current.version == 2)
        server.cloud.nodes.clear()
        wait_until(lambda: app.state.node.catalog.current.version == 1)
    lines = events(capsys)
    names = [line["event"] for line in lines]
    assert names.count("sync_failed") >= 2
    assert names.count("node_registered") == 2
    order = [name for name in names if name in ("node_registered", "catalog_applied", "sync_recovered")]
    assert order[:3] == ["node_registered", "catalog_applied", "sync_recovered"]
    applied = [line for line in lines if line["event"] == "catalog_applied"]
    assert [(line["artworks"], line["added"], line["removed"], line["downloaded_images"]) for line in applied] == [
        (3, 3, 0, 6), (2, 0, 1, 0), (2, 0, 0, 0),
    ]  # fmt: skip


def test_the_attempts_slow_down_up_to_the_interval(env, server, monkeypatch, capsys):
    setup_logs("rome", "INFO")
    server.cloud.faults.register_status = 403
    delays = []

    async def no_wait(delay_s):
        delays.append(delay_s)
        if len(delays) == 7:
            raise RuntimeError("enough")

    # Only the name used by the synchronizer: the mock server runs on the real `asyncio`.
    monkeypatch.setattr("artlens_edge.catalog.sync.asyncio", SimpleNamespace(sleep=no_wait, to_thread=asyncio.to_thread))

    async def main():
        node = Node(env | {"CLOUD_URL": server.url})
        await node.restart()
        try:
            await node.synchronizer.run()
        finally:
            await node.stop()

    with pytest.raises(RuntimeError, match="enough"):
        asyncio.run(main())
    assert delays == [2, 4, 8, 16, 30, 30, 30]
    output = capsys.readouterr().out
    assert "check NODE_ID and NODE_TOKEN" in output
    assert "node-secret" not in output


def test_unexpected_problems_do_not_stop_the_synchronization(env, server, monkeypatch, capsys):
    setup_logs("rome", "INFO")

    attempts = []

    def full_disk(*_):
        attempts.append(1)
        raise OSError("no space left")

    monkeypatch.setattr(CatalogStore, "activate", full_disk)
    app = create_app(load_settings(env | {"CLOUD_URL": server.url, "SYNC_INTERVAL_S": "0.05"}), fake_models())
    with TestClient(app):
        wait_until(lambda: len(attempts) >= 2)
        monkeypatch.undo()
        wait_until(lambda: app.state.node.catalog.current.version == 1)
    failures = [line for line in events(capsys) if line["event"] == "sync_failed"]
    assert failures[0]["reason"] == "OSError"
    assert "no space left" in failures[0]["traceback"]


def test_an_unusable_folder_is_reported(env, tmp_path):
    (tmp_path / "file").write_text("not a folder")
    with pytest.raises(Exception, match=re.escape("DATA_DIR: the folder cannot be used")):
        create_app(load_settings(env | {"DATA_DIR": str(tmp_path / "file")}), fake_models())
