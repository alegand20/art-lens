"""Start the node: `python -m artlens_edge`."""

import logging
import sys

import uvicorn

from .api.app import create_app
from .config import ConfigError, load_settings
from .logs import log, setup_logs


def main() -> int:
    try:
        settings = load_settings()
        setup_logs(settings.node_id, settings.log_level)
        app = create_app(settings)
    except ConfigError as error:
        print(f"Invalid configuration, see .env.example:\n{error}", file=sys.stderr)
        return 2

    log(
        "node_starting",
        center=[settings.center_lat, settings.center_lon],
        radius_m=settings.radius_m,
        base_url=settings.base_url,
        cloud_url=settings.cloud_url,
        auth_mode=settings.auth_mode,
    )
    if settings.auth_mode == "test":
        log("test_authentication_enabled", logging.WARNING, detail="Tokens are not verified")

    # Inside the container the port is fixed; compose.yaml chooses the one of the host.
    uvicorn.run(app, host="0.0.0.0", port=8000, log_config=None, access_log=False)
    return 0


if __name__ == "__main__":
    sys.exit(main())
