"""Weights that are too big for GitHub. `python -m artlens_edge.vision.weights` downloads the missing ones."""

import sys
from dataclasses import dataclass
from hashlib import file_digest, sha256
from pathlib import Path

import httpx2

from ..config import ConfigError


@dataclass(frozen=True)
class Weights:
    file: str
    # The address contains the exact version, so the file can never change.
    url: str
    size: int
    sha256: str


MEGALOC = Weights(
    file="megaloc.safetensors",
    url="https://huggingface.co/gberton/MegaLoc/resolve/a0f34722c4297ff787e022433799250180860af7/model.safetensors",
    size=914_577_436,
    sha256="d4f9f2bcb60018f91eb6a8e061ed054fd55654e10c2569cf13841ea986ffb4f8",
)
# DISK and LightGlue together. Only the nodes with a graphics card use it.
LIGHTGLUE = Weights(
    file="lightglue_disk.safetensors",
    url="https://huggingface.co/ETH-CVG/lightglue_disk/resolve/2df49cd2b07eda0b72cf62a56ece8b5cf0fff02e/model.safetensors",
    size=54_314_488,
    sha256="dd831d7372c85bc8b7aa1a5e17d6aee20fb13049d3aaf6fc3753734bdf1dd02b",
)
ALL = (MEGALOC, LIGHTGLUE)


def find(weights: Weights, folder: Path) -> Path:
    """The path of the file, already checked. Raises `ConfigError`."""
    path = folder / weights.file
    try:
        with path.open("rb") as file:
            right = file_digest(file, "sha256").hexdigest() == weights.sha256
    except OSError:
        raise ConfigError(f"MODELS_DIR: {weights.file} is missing, see models/README.md") from None
    if not right:
        raise ConfigError(f"MODELS_DIR: {weights.file} is not the expected file, see models/README.md")
    return path


def download(weights: Weights, folder: Path) -> None:
    """The file appears only when it is complete and its hash is right."""
    target = folder / weights.file
    partial = target.with_suffix(".part")
    digest, received, shown = sha256(), 0, 0
    try:
        with httpx2.stream("GET", weights.url, follow_redirects=True, timeout=30) as response:
            response.raise_for_status()
            with partial.open("wb") as file:
                for chunk in response.iter_bytes():
                    file.write(chunk)
                    digest.update(chunk)
                    received += len(chunk)
                    if received >= shown + weights.size // 10:
                        shown = received
                        print(f"{weights.file}: {received // 1_000_000} of {weights.size // 1_000_000} MB", flush=True)
        if digest.hexdigest() != weights.sha256:
            raise ConfigError(f"{weights.file}: the hash of the downloaded file is wrong")
        partial.replace(target)
    finally:
        partial.unlink(missing_ok=True)


def main(folder: Path) -> int:
    for weights in ALL:
        try:
            find(weights, folder)
        except ConfigError:
            try:
                download(weights, folder)
            except (httpx2.HTTPError, OSError, ConfigError) as error:
                print(f"{weights.file}: {type(error).__name__} {error}", file=sys.stderr)
                return 1
        print(f"{weights.file}: ready")
    return 0


if __name__ == "__main__":
    sys.exit(main(Path(sys.argv[1] if len(sys.argv) > 1 else "/models")))
