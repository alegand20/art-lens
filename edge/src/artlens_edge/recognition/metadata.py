"""What the app says about the photo: `RecognitionMetadata` of the contract. Unknown fields are ignored."""

from typing import Annotated, Literal

from pydantic import BaseModel, ConfigDict, Field

# `\z` and not `$`, which would accept a final newline.
_HEX = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"
ArtworkId = Annotated[str, Field(pattern=rf"^(wd:Q[1-9][0-9]*|art:{_HEX})\z")]


class _Received(BaseModel):
    model_config = ConfigDict(frozen=True, allow_inf_nan=False)


class PhotoPosition(_Received):
    lat: float = Field(ge=-90, le=90)
    lon: float = Field(ge=-180, le=180)
    accuracy_m: float | None = Field(default=None, ge=0)


class RecognitionMetadata(_Received):
    request_id: str = Field(pattern=rf"^(?i:{_HEX})\z")
    captured_at: str = Field(pattern=r"^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(\.\d+)?Z\z")
    mode: Literal["on_site", "image_only"]
    location: PhotoPosition | None = None
    # The compass is often wrong by tens of degrees: the edge checks the value but does not use it.
    heading_deg: float | None = Field(default=None, ge=0, lt=360)
    heading_accuracy_deg: float | None = Field(default=None, ge=0)
    candidate_ids: tuple[ArtworkId, ...] = ()
    excluded_ids: tuple[ArtworkId, ...] = ()
    ocr_text: str | None = None
    language: str = "it"
