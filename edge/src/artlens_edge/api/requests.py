"""One log line for every request, a contract error for every unexpected failure, and the simulated delay."""

import asyncio
import logging
import time

from starlette.requests import ClientDisconnect
from starlette.types import ASGIApp, Message, Receive, Scope, Send

from ..logs import log, new_request_id, request_id
from .errors import error_response


class RequestLog:
    """Plain ASGI middleware: it does not buffer bodies and does not hide client disconnections."""

    def __init__(self, app: ASGIApp, delay_ms: int = 0) -> None:
        self._app = app
        self._delay_ms = delay_ms

    async def __call__(self, scope: Scope, receive: Receive, send: Send) -> None:
        if scope["type"] != "http":
            await self._app(scope, receive, send)
            return

        request_id.set(new_request_id())
        start = time.perf_counter()
        status: int | None = None

        async def send_and_note(message: Message) -> None:
            nonlocal status
            if message["type"] == "http.response.start":
                status = message["status"]
                if self._delay_ms:
                    # The work is finished: the wait does not slow down the other photos and is not in `edge_ms`.
                    await asyncio.sleep(self._delay_ms / 1000)
            await send(message)

        try:
            await self._app(scope, receive, send_and_note)
        except ClientDisconnect:
            log("client_disconnected")
        except Exception:
            log("request_failed", logging.ERROR, exc_info=True)
            if status is not None:
                raise  # The answer has already started: the server closes the connection.
            # 503 and not 500: the contract makes the app try the next node.
            response = error_response(503, "unavailable", "Unexpected error in the edge node")
            await response(scope, receive, send_and_note)
        finally:
            # The route is a template such as `/v1/references/{image_id}/thumbnail`; no query string.
            route = getattr(scope.get("route"), "path", None)
            log(
                "request",
                method=scope["method"],
                route=route,
                status=status,
                duration_ms=round((time.perf_counter() - start) * 1000, 1),
                # Part of `duration_ms`. Without a delay the field is not there.
                **({"simulated_delay_ms": self._delay_ms} if self._delay_ms and status is not None else {}),
            )
