"""Cards received from the cloud. Unknown fields are kept and passed on to the app as they are."""

from typing import Annotated, Any, Literal

from pydantic import BaseModel, ConfigDict, Field, model_validator

CatalogVersion = Annotated[int, Field(ge=0)]

# `\z` and not `$`, which would accept a final newline.
HEX = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"
# With another identifier the cloud would refuse the photos for which the edge suggests this artwork.
ArtworkId = Annotated[str, Field(pattern=rf"^(wd:Q[1-9][0-9]*|art:{HEX})\z")]


class _Received(BaseModel):
    model_config = ConfigDict(extra="allow", frozen=True)


class Point(_Received):
    lat: float = Field(ge=-90, le=90)
    lon: float = Field(ge=-180, le=180)


class Reference(_Received):
    image_id: str = Field(pattern=r"^[A-Za-z0-9_-]+\z")
    revision: int = Field(ge=1)
    # Also the name of the file on disk, so the pattern matters.
    sha256: str = Field(pattern=r"^[0-9a-f]{64}\z")
    source_url: str
    author: str | None
    license: str
    asset_path: str = Field(pattern=r"^/v1/assets/")


class Artwork(_Received):
    """Only verified artworks with a position and at least one image can reach a node."""

    artwork_id: ArtworkId
    name: str = Field(min_length=1)
    description: str
    type: str
    location: Point
    verification_status: Literal["verified"]
    sources: list[dict[str, Any]] = Field(min_length=1)
    image: dict[str, Any] | None
    node_id: str
    revision: int = Field(ge=1)
    references: list[Reference] = Field(min_length=1)


class SyncAnswer(BaseModel):
    node_id: str
    catalog_version: CatalogVersion
    unchanged: bool
    artworks: list[Artwork]

    @model_validator(mode="after")
    def _identifiers_are_unique(self) -> "SyncAnswer":
        for name, values in {
            "artwork_id": [artwork.artwork_id for artwork in self.artworks],
            "image_id": [reference.image_id for artwork in self.artworks for reference in artwork.references],
        }.items():
            if len(values) != len(set(values)):
                raise ValueError(f"the same {name} appears more than once")
        return self
