"""Configuration of the node, read from environment variables."""

import os
from collections.abc import Mapping
from pathlib import Path
from typing import Annotated, Literal

from pydantic import (
    AfterValidator,
    AnyHttpUrl,
    BaseModel,
    ConfigDict,
    Field,
    SecretStr,
    TypeAdapter,
    ValidationError,
    ValidationInfo,
    field_validator,
)
from pydantic_core import PydanticCustomError

Latitude = Annotated[float, Field(ge=-90, le=90, allow_inf_nan=False)]
Longitude = Annotated[float, Field(ge=-180, le=180, allow_inf_nan=False)]

_url = TypeAdapter(AnyHttpUrl)


def _base_url(value: str) -> str:
    """Check the address and remove the final slash, so that `/v1/...` can be appended."""
    try:
        url = _url.validate_python(value)
    except ValidationError:
        raise ValueError("must be an http or https address") from None
    # These addresses are logged and sent to the other tiers.
    if url.username or url.password or url.query or url.fragment:
        raise ValueError("must not contain credentials, query or fragment")
    return str(url).rstrip("/")


BaseUrl = Annotated[str, AfterValidator(_base_url)]


class ConfigError(Exception):
    """The configuration is not usable. The message never contains the values."""


class Settings(BaseModel):
    """The aliases are the names of the environment variables."""

    model_config = ConfigDict(frozen=True, extra="ignore")

    # `\Z` and not `$`, which would accept a final newline.
    node_id: str = Field(alias="NODE_ID", pattern=r"^[a-z0-9-]+\z")
    center_lat: Latitude = Field(alias="NODE_LAT")
    center_lon: Longitude = Field(alias="NODE_LON")
    radius_m: float = Field(alias="NODE_RADIUS_M", gt=0, allow_inf_nan=False)
    base_url: BaseUrl = Field(alias="NODE_BASE_URL")
    node_token: SecretStr = Field(alias="NODE_TOKEN", min_length=1)
    cloud_url: BaseUrl = Field(alias="CLOUD_URL")
    # No default: the test mode must always be a visible choice.
    auth_mode: Literal["test", "firebase"] = Field(alias="AUTH_MODE")
    firebase_project_id: str | None = Field(
        alias="FIREBASE_PROJECT_ID", default=None, pattern=r"^[a-z0-9-]+\z", validate_default=True
    )
    log_level: Literal["DEBUG", "INFO", "WARNING", "ERROR"] = Field(alias="LOG_LEVEL", default="INFO")
    sync_interval_s: float = Field(alias="SYNC_INTERVAL_S", default=30, gt=0, allow_inf_nan=False)
    # Longest wait for the cloud to recognize a photo, enough to start it too. The app waits longer for the edge.
    cloud_timeout_s: float = Field(alias="CLOUD_TIMEOUT_S", default=60, gt=0, allow_inf_nan=False)
    # Recognition on the edge. The values are explained in README.md.
    edge_model: Literal["megaloc-322"] = Field(alias="EDGE_MODEL", default="megaloc-322")
    device: Literal["auto", "gpu", "cpu"] = Field(alias="DEVICE", default="auto")
    gpu_min_free_mb: int = Field(alias="GPU_MIN_FREE_MB", default=4000, ge=0)
    # Big monuments are photographed from far away, and a wider search did not bring more wrong answers.
    search_radius_m: float = Field(alias="SEARCH_RADIUS_M", default=1000, gt=0, allow_inf_nan=False)
    max_gps_error_m: float = Field(alias="MAX_GPS_ERROR_M", default=100, ge=0, allow_inf_nan=False)
    # Similarity between images of different artworks. It gives the score a scale that does not depend on the model.
    similarity_mean: float = Field(alias="SIMILARITY_MEAN", default=0.0463, allow_inf_nan=False)
    similarity_deviation: float = Field(alias="SIMILARITY_DEVIATION", default=0.0425, gt=0, allow_inf_nan=False)
    # Second look at the most similar artworks. auto: lightglue with the graphics card, otherwise sift.
    details: Literal["auto", "lightglue", "sift", "off"] = Field(alias="DETAILS", default="auto")
    details_artworks: int = Field(alias="DETAILS_ARTWORKS", default=5, ge=1)
    details_weight: float = Field(alias="DETAILS_WEIGHT", default=1, ge=0, allow_inf_nan=False)
    # One threshold for each method, because the points found are not comparable. The first one is for `off`.
    min_score: float = Field(alias="MIN_SCORE", default=6.8, allow_inf_nan=False)
    min_score_lightglue: float = Field(alias="MIN_SCORE_LIGHTGLUE", default=11.6, allow_inf_nan=False)
    min_score_sift: float = Field(alias="MIN_SCORE_SIFT", default=10.3, allow_inf_nan=False)
    max_pending: int = Field(alias="MAX_PENDING", default=8, ge=1)
    # Added to every answer, to act as a node that is far away. With more than a second Docker, which waits 2 s for
    # `/v1/health`, could take a slow node for a broken one.
    simulated_delay_ms: int = Field(alias="SIMULATED_DELAY_MS", default=0, ge=0, le=1000)
    # Folders of the container, see compose.yaml.
    data_dir: Path = Field(alias="DATA_DIR", default=Path("/data"))
    models_dir: Path = Field(alias="MODELS_DIR", default=Path("/models"))

    @field_validator("firebase_project_id")
    @classmethod
    def _needed_by_firebase(cls, value: str | None, info: ValidationInfo) -> str | None:
        if value is None and info.data.get("auth_mode") == "firebase":
            raise PydanticCustomError("missing", "missing")
        return value


def load_settings(env: Mapping[str, str] | None = None) -> Settings:
    """Read the settings. An empty variable counts as missing."""
    source = os.environ if env is None else env
    values = {name: value.strip() for name, value in source.items() if value.strip()}
    try:
        return Settings.model_validate(values)
    except ValidationError as error:
        problems = []
        for item in error.errors(include_input=False, include_url=False, include_context=False):
            # A missing optional value has the name of the field, which is the same in lowercase.
            name = str(item["loc"][0]).upper()
            problems.append(f"{name}: {'missing' if item['type'] == 'missing' else item['msg']}")
        raise ConfigError("\n".join(problems)) from None
