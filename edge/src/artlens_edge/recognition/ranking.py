"""Which artworks can be in the photo, and how much each one looks like it."""

from dataclasses import dataclass

import numpy as np

from ..catalog.distance import distance_m
from ..catalog.models import Artwork, Point
from ..catalog.store import Catalog
from ..config import Settings
from .metadata import RecognitionMetadata


@dataclass(frozen=True)
class Match:
    artwork: Artwork
    # Cosine between the photo and the most similar image of the artwork.
    similarity: float
    # The similarity on a scale that does not depend on the model. It is not a probability.
    score: float


def candidates(catalog: Catalog, metadata: RecognitionMetadata, settings: Settings) -> list[int]:
    """Positions in `catalog.artworks`. Without a position of the photo, all but the excluded ones."""
    allowed = [n for n, artwork in enumerate(catalog.artworks) if artwork.artwork_id not in metadata.excluded_ids]
    if metadata.mode == "image_only" or metadata.location is None:
        return allowed
    here = Point(lat=metadata.location.lat, lon=metadata.location.lon)
    error_m = metadata.location.accuracy_m
    # An unknown error counts as the biggest one.
    extra_m = settings.max_gps_error_m if error_m is None else min(error_m, settings.max_gps_error_m)
    radius_m = settings.search_radius_m + extra_m
    return [n for n in allowed if distance_m(here, catalog.artworks[n].location) <= radius_m]


def rank(catalog: Catalog, among: list[int], embedding: bytes, settings: Settings) -> list[Match]:
    """The artworks in `among`, from the most similar. For every artwork only its best image counts."""
    if not among:
        return []
    similarities = catalog.edge_embeddings @ np.frombuffer(embedding, "<f4")
    best = np.full(len(catalog.artworks), -np.inf)
    np.maximum.at(best, catalog.edge_owners, similarities)
    matches = [
        Match(
            artwork=catalog.artworks[n],
            similarity=float(best[n]),
            score=float((best[n] - settings.similarity_mean) / settings.similarity_deviation),
        )
        for n in among
    ]
    # With the same score the identifier decides, so that the answer never changes between two requests.
    return sorted(matches, key=lambda match: (-match.score, match.artwork.artwork_id))
