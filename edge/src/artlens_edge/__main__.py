"""Start the node: `python -m artlens_edge`."""

import logging
import sys

import uvicorn

from .api.app import create_app
from .config import ConfigError, load_settings
from .logs import log, setup_logs


def main() -> int:
    failures: list[Exception] = []

    def stop(error: Exception) -> None:
        failures.append(error)
        server.should_exit = True

    try:
        settings = load_settings()
        setup_logs(settings.node_id, settings.log_level)
        app = create_app(settings, on_failure=stop)
    except ConfigError as error:
        return _report(error)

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
    if settings.simulated_delay_ms:
        log("simulated_delay_enabled", logging.WARNING, simulated_delay_ms=settings.simulated_delay_ms)

    # Inside the container the port is fixed; compose.yaml chooses the one of the host.
    server = uvicorn.Server(uvicorn.Config(app, host="0.0.0.0", port=8000, log_config=None, access_log=False))
    server.run()
    return _report(failures[0]) if failures else 0


def _report(error: Exception) -> int:
    """A wrong configuration explains itself; anything else needs the traceback."""
    if not isinstance(error, ConfigError):
        raise error
    print(f"Invalid configuration, see .env.example:\n{error}", file=sys.stderr)
    return 2


if __name__ == "__main__":
    sys.exit(main())
