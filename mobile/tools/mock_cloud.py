#!/usr/bin/env python3
"""MOCK cloud, to develop the app without Google Cloud and without spending credits. It only needs Python.

It answers as in the API contract. It only logs whether a token is there: it never checks nor prints it. The nodes are
INVENTED: they are the mock edges of tools/mock_edge.py on this computer, and their names start with `mock-`.

- `GET /v1/nodes`: the nodes, sorted as the real cloud does.

    python3 tools/mock_cloud.py                                    one node in Rome, http://localhost:8000
    python3 tools/mock_cloud.py --nodes mock-rome-2 mock-rome      see NODES
    python3 tools/mock_cloud.py --nodes                            no node
    python3 tools/mock_cloud.py --status 503                       always an error, also 401 and 429
    python3 tools/mock_cloud.py --delay 12                         it answers after 12 seconds

Then, with the phone connected: adb reverse tcp:8100 tcp:8100
"""

import argparse
import json
import math
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlsplit

ERRORS = {400: "invalid_request", 401: "unauthorized", 404: "not_found", 429: "busy", 503: "unavailable"}
EARTH_RADIUS_M = 6_371_000
ROME, NEW_YORK = {"lat": 41.8967, "lon": 12.4822}, {"lat": 40.758, "lon": -73.9855}

# Name: centre, port on this computer, compute_level (2 = with a graphics card).
NODES = {
    "mock-rome": (ROME, 8000, 1),
    "mock-rome-2": (ROME, 8001, 2),
    "mock-new-york": (NEW_YORK, 8002, 2),
}
RADIUS_M = 10_000


def distance_m(lat: float, lon: float, point: dict) -> float:
    a, b = math.radians(lat), math.radians(point["lat"])
    half = math.sin((b - a) / 2) ** 2 + math.cos(a) * math.cos(b) * math.sin(math.radians(point["lon"] - lon) / 2) ** 2
    return 2 * EARTH_RADIUS_M * math.asin(math.sqrt(half))


def nodes_for(names: list[str], query: dict[str, list[str]]) -> dict:
    """Raises ValueError when the position is wrong or incomplete."""
    if ("lat" in query) != ("lon" in query):
        raise ValueError("lat and lon go together")
    if "lat" in query:
        lat, lon = float(query["lat"][0]), float(query["lon"][0])
        if not (-90 <= lat <= 90 and -180 <= lon <= 180):
            raise ValueError("position out of range")

        def preference(name: str) -> tuple:
            center, _, level = NODES[name]
            distance = distance_m(lat, lon, center)
            covers = distance <= RADIUS_M
            return not covers, -level if covers else 0, distance

        names = sorted(names, key=preference)
    now = time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime())
    return {
        "nodes": [
            {
                "node_id": name,
                "center": NODES[name][0],
                "radius_m": RADIUS_M,
                "base_url": f"http://localhost:{NODES[name][1]}",
                "last_seen": now,
                "enabled": True,
            }
            for name in names
        ]
    }


class Handler(BaseHTTPRequestHandler):
    status = 200
    delay = 0.0
    nodes = ["mock-rome"]

    def do_GET(self) -> None:
        url = urlsplit(self.path)
        time.sleep(self.delay)
        if self.status != 200:
            self.fail(self.status)
        elif url.path == "/v1/health":
            self.answer(200, {"status": "ok", "api_version": "v1"})
        elif url.path == "/v1/nodes":
            try:
                self.answer(200, nodes_for(self.nodes, parse_qs(url.query)))
            except ValueError:
                self.fail(400)
        else:
            self.fail(404)

    def fail(self, status: int) -> None:
        self.answer(status, {"error": {"code": ERRORS[status], "message": "Answer of the MOCK cloud"}})

    def answer(self, status: int, body: dict) -> None:
        # The path only: the query contains the position of the user.
        token = "with a token" if self.headers.get("Authorization", "").startswith("Bearer ") else "WITHOUT token"
        print(f"MOCK CLOUD {urlsplit(self.path).path} {token} -> {status}", flush=True)
        data = json.dumps(body, ensure_ascii=False).encode()
        try:
            self.send_response(status)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(data)))
            self.end_headers()
            self.wfile.write(data)
        except (BrokenPipeError, ConnectionResetError):
            print("MOCK CLOUD the app did not wait for the answer", flush=True)

    def log_message(self, *args: object) -> None:
        """The default log would print the position."""


def main() -> None:
    parser = argparse.ArgumentParser(description="MOCK cloud for the development of the app")
    parser.add_argument("--port", type=int, default=8100)
    parser.add_argument("--nodes", nargs="*", choices=list(NODES), default=["mock-rome"], help="nodes in the list")
    parser.add_argument("--status", type=int, choices=[401, 429, 503], help="always answer with this error")
    parser.add_argument("--delay", type=float, default=0, metavar="SECONDS", help="wait before every answer")
    args = parser.parse_args()
    Handler.status, Handler.delay, Handler.nodes = args.status or 200, args.delay, args.nodes
    print(f"MOCK CLOUD on http://localhost:{args.port}, nodes: {', '.join(args.nodes) or 'none'}. Ctrl+C to stop.", flush=True)
    try:
        ThreadingHTTPServer(("127.0.0.1", args.port), Handler).serve_forever()
    except KeyboardInterrupt:
        pass


if __name__ == "__main__":
    main()
