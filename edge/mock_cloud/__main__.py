"""Start the mock cloud: `python -m mock_cloud`."""

import os
from pathlib import Path

import uvicorn

from .app import create_app
from .state import MockCloud

if __name__ == "__main__":
    folder = Path(os.environ.get("MOCK_CATALOG_DIR") or Path(__file__).parent / "sample")
    uvicorn.run(create_app(MockCloud(folder)), host="0.0.0.0", port=9000)
