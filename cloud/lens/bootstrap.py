"""Explicit manual upload, only after deployment and review."""

import argparse

from .core import seed
from .runtime import backend
from .seed import ROME, ROOT


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument(
        "--publish-reviewed-catalog", action="store_true", required=True
    )
    parser.parse_args()
    if {p.stem for p in ROOT.glob("Q*.json")} != set(ROME):
        parser.error("Review all seed cards before uploading")
    print(seed(backend(), ROOT, selection=ROME)["versions"])


if __name__ == "__main__":
    main()
