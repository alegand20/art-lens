"""Servers on a real local port: connections, interruptions and shutdowns are real."""

import threading
import time
from pathlib import Path

import uvicorn
from fastapi import FastAPI

from mock_cloud.app import create_app
from mock_cloud.state import MockCloud

SAMPLE = Path(__file__).parents[1] / "mock_cloud" / "sample"


class Server:
    """Any app on a real local port."""

    def __init__(self, app: FastAPI) -> None:
        self._app = app
        self.port = 0  # Any free port the first time, then always the same.
        self.start()

    @property
    def url(self) -> str:
        return f"http://127.0.0.1:{self.port}"

    def start(self) -> None:
        config = uvicorn.Config(self._app, host="127.0.0.1", port=self.port, log_config=None)
        self._server = uvicorn.Server(config)
        self._thread = threading.Thread(target=self._server.run, daemon=True)
        self._thread.start()
        wait_until(lambda: self._server.started)
        self.port = self._server.servers[0].sockets[0].getsockname()[1]

    def stop(self) -> None:
        self._server.should_exit = True
        self._thread.join(timeout=10)
        assert not self._thread.is_alive()


class MockServer(Server):
    def __init__(self) -> None:
        self.cloud = MockCloud(SAMPLE)
        super().__init__(create_app(self.cloud))


def wait_until(condition, timeout_s: float = 10) -> None:
    deadline = time.monotonic() + timeout_s
    while not condition():
        assert time.monotonic() < deadline, "timeout"
        time.sleep(0.01)
