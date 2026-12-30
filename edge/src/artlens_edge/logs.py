"""Structured logs: one JSON object per line, on standard output.

Never log photos, tokens, query strings (they contain the position of the user) or request bodies.
"""

import json
import logging
import sys
import uuid
from contextvars import ContextVar
from datetime import UTC, datetime

# The recognition request replaces the generated value with the `request_id` sent by the app.
request_id: ContextVar[str | None] = ContextVar("request_id", default=None)

_logger = logging.getLogger("artlens_edge")


class JsonFormatter(logging.Formatter):
    def __init__(self, node_id: str) -> None:
        super().__init__()
        self._node_id = node_id

    def format(self, record: logging.LogRecord) -> str:
        time = datetime.fromtimestamp(record.created, UTC).isoformat(timespec="milliseconds")
        line = {
            "time": time.replace("+00:00", "Z"),
            "level": record.levelname,
            "event": record.getMessage(),
            "node_id": self._node_id,
            "request_id": request_id.get(),
            **getattr(record, "fields", {}),
        }
        if record.exc_info:
            line["traceback"] = self.formatException(record.exc_info)
        return json.dumps(line, ensure_ascii=False, default=str)


def setup_logs(node_id: str, level: str) -> None:
    handler = logging.StreamHandler(sys.stdout)
    handler.setFormatter(JsonFormatter(node_id))
    logging.basicConfig(level=level, handlers=[handler], force=True)
    # Uvicorn uses the same format. Its access log is off because it prints the query string.
    for name in ("uvicorn", "uvicorn.error"):
        logger = logging.getLogger(name)
        logger.handlers.clear()
        logger.propagate = True
    logging.getLogger("uvicorn.access").disabled = True
    # The HTTP client logs full addresses, which can contain a position.
    for name in ("httpx2", "httpcore2"):
        logging.getLogger(name).setLevel(logging.WARNING)


def log(event: str, level: int = logging.INFO, exc_info: bool = False, **fields: object) -> None:
    _logger.log(level, event, exc_info=exc_info, extra={"fields": fields})


def new_request_id() -> str:
    return str(uuid.uuid4())
