#!/usr/bin/env python3
"""MOCK edge node, to develop the app before the real one is ready. It only needs Python.

It answers `GET /v1/artworks` and `GET /v1/health` as in the API contract, with the catalogue of
tools/mock_catalog.json. It recognizes nothing and does not check tokens. Its node_id is `mock-rome`.

    python3 tools/mock_edge.py                            normal answers
    python3 tools/mock_edge.py --status 503               always an error, also 401 and 429
    python3 tools/mock_edge.py --embedding-version other  catalogue made with another model

Then, with the phone connected: adb reverse tcp:8000 tcp:8000
"""

import argparse
import json
import math
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qs, urlsplit

CATALOG = json.loads((Path(__file__).resolve().parent / "mock_catalog.json").read_text("utf-8"))
ERRORS = {400: "invalid_request", 401: "unauthorized", 404: "not_found", 429: "busy", 503: "unavailable"}
EARTH_RADIUS_M = 6_371_000


def distance_m(lat: float, lon: float, point: dict) -> float:
    a, b = math.radians(lat), math.radians(point["lat"])
    half = math.sin((b - a) / 2) ** 2 + math.cos(a) * math.cos(b) * math.sin(math.radians(point["lon"] - lon) / 2) ** 2
    return 2 * EARTH_RADIUS_M * math.asin(math.sqrt(half))


def nearby(query: dict[str, list[str]], embedding_version: str) -> dict:
    """Raises KeyError or ValueError when a parameter is missing or wrong."""
    lat, lon = float(query["lat"][0]), float(query["lon"][0])
    radius_m, limit = float(query.get("radius_m", ["300"])[0]), int(query.get("limit", ["50"])[0])
    if not (-90 <= lat <= 90 and -180 <= lon <= 180 and radius_m > 0 and limit >= 1):
        raise ValueError("parameter out of range")
    found = sorted((distance_m(lat, lon, artwork["location"]), i) for i, artwork in enumerate(CATALOG["artworks"]))
    found = [CATALOG["artworks"][i] for distance, i in found if distance <= radius_m]
    return {
        "node_id": "mock-rome",
        "catalog_version": 1,
        "embedding_version": embedding_version,
        "total_in_radius": len(found),
        "artworks": found[:limit],
    }


class Handler(BaseHTTPRequestHandler):
    status = 200
    embedding_version = CATALOG["embedding_version"]

    def do_GET(self) -> None:
        url = urlsplit(self.path)
        if self.status != 200:
            self.fail(self.status)
        elif url.path == "/v1/health":
            self.answer(200, {"status": "ok", "api_version": "v1"})
        elif url.path == "/v1/artworks":
            try:
                self.answer(200, nearby(parse_qs(url.query), self.embedding_version))
            except (KeyError, ValueError):
                self.fail(400)
        else:
            self.fail(404)

    def fail(self, status: int) -> None:
        self.answer(status, {"error": {"code": ERRORS[status], "message": "Answer of the MOCK edge"}})

    def answer(self, status: int, body: dict) -> None:
        data = json.dumps(body, ensure_ascii=False).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)
        # The path only: the query contains the position of the user.
        print(f"MOCK EDGE {urlsplit(self.path).path} -> {status}, {len(data)} bytes", flush=True)

    def log_message(self, *args: object) -> None:
        """The default log would print the position."""


def main() -> None:
    parser = argparse.ArgumentParser(description="MOCK edge node for the development of the app")
    parser.add_argument("--port", type=int, default=8000)
    parser.add_argument("--status", type=int, choices=[401, 429, 503], help="always answer with this error")
    parser.add_argument("--embedding-version", default=CATALOG["embedding_version"])
    args = parser.parse_args()
    Handler.status = args.status or 200
    Handler.embedding_version = args.embedding_version
    print(f"MOCK EDGE on http://localhost:{args.port}, {len(CATALOG['artworks'])} artworks. Ctrl+C to stop.", flush=True)
    try:
        ThreadingHTTPServer(("127.0.0.1", args.port), Handler).serve_forever()
    except KeyboardInterrupt:
        pass


if __name__ == "__main__":
    main()
