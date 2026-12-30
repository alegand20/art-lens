"""The working parts of the node. They exist only when the models are ready."""

import sqlite3
from dataclasses import dataclass

from .catalog.store import CatalogStore
from .cloud import CloudRecognizer
from .config import ConfigError, Settings
from .itineraries.store import ItineraryStore
from .recognition.recognizer import Recognizer
from .vision.models import Models


@dataclass(frozen=True)
class Node:
    catalog: CatalogStore
    itineraries: ItineraryStore
    recognizer: Recognizer
    # For the photos that the recognizer does not know.
    cloud: CloudRecognizer
    compute_level: int


def open_node(settings: Settings, models: Models) -> Node:
    """Open the local copies. It is slow only when the embeddings must be computed again."""
    try:
        catalog = CatalogStore(settings.data_dir, settings.node_id, settings.cloud_url, models)
        itineraries = ItineraryStore(settings.data_dir, settings.node_id, settings.cloud_url)
    except (OSError, sqlite3.Error) as error:
        raise ConfigError(f"DATA_DIR: the folder cannot be used ({error})") from None
    recognizer = Recognizer(settings, catalog, models)
    return Node(catalog, itineraries, recognizer, CloudRecognizer(settings), models.compute_level)
