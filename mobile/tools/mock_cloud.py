#!/usr/bin/env python3
"""MOCK cloud, to develop the app without Google Cloud and without spending credits. It only needs Python.

It answers as in the API contract. It only logs whether a token is there: it never checks nor prints it. The nodes are
INVENTED: they are the mock edges of tools/mock_edge.py on this computer, and their names start with `mock-`.

- `GET /v1/nodes`: the nodes, sorted as the real cloud does.
- `POST /v1/recognize`: it checks the request but never looks at the photo. The artworks in the answer are INVENTED.
- `GET /v1/recognitions/{request_id}`: outcome of a photo already received. As in the real cloud, the same request is never
  searched twice, also when the app closes the connection.
- `GET /v1/itineraries` and `GET /v1/itineraries/{itinerary_id}`: the invented itineraries of tools/mock_itineraries.py.
- `/v1/history`: history of each user, only in memory. The user is read from the token, which is NOT verified.

    python3 tools/mock_cloud.py                                    one node in Rome, http://localhost:8000
    python3 tools/mock_cloud.py --nodes mock-rome-2 mock-rome      see NODES
    python3 tools/mock_cloud.py --nodes                            no node
    python3 tools/mock_cloud.py --status 503                       always an error, also 401 and 429
    python3 tools/mock_cloud.py --delay 12                         the list of the nodes arrives after 12 seconds
    python3 tools/mock_cloud.py --photo unknown                    another answer to the photos, see PHOTO_CASES
    python3 tools/mock_cloud.py --photo-delay 60                   it needs 60 seconds for every photo
    python3 tools/mock_cloud.py --busy 2                           429 to the first 2 photos
    python3 tools/mock_cloud.py --history 503                      the history does not work, 400 refuses the entries
    python3 tools/mock_cloud.py --itineraries old                  as version 1.3.1: no itineraries, and the history forgets
                                                                   `origin`. Also none, list-only and unavailable
    python3 tools/mock_cloud.py --edge-photos 10                   as if the edge had sent it the photos: it finishes
                                                                   10 seconds after the first question

Then, with the phone connected: adb reverse tcp:8100 tcp:8100
"""

import argparse
import base64
import json
import threading
import time
import uuid
from collections.abc import Callable
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlsplit

from mock_edge import MAX_PHOTO_BYTES, check_photo_request, invented_artwork, read_form
from mock_itineraries import CASES, answer_itineraries, distance_m

ERRORS = {400: "invalid_request", 401: "unauthorized", 404: "not_found", 429: "busy", 503: "unavailable"}
ROME, NEW_YORK = {"lat": 41.8967, "lon": 12.4822}, {"lat": 40.758, "lon": -73.9855}

# Name: centre, port on this computer, compute_level (2 = with a graphics card).
NODES = {
    "mock-rome": (ROME, 8000, 1),
    "mock-rome-2": (ROME, 8001, 2),
    "mock-new-york": (NEW_YORK, 8002, 2),
}
RADIUS_M = 10_000

# Answers to the photos that are errors: status and code of the API contract.
PHOTO_ERRORS = {
    "unauthorized": (401, "unauthorized"),
    "too_large": (413, "image_too_large"),
    "busy": (429, "busy"),
    "unavailable": (503, "unavailable"),
}
PHOTO_CASES = ["recognized", "uncertain", "unknown", *PHOTO_ERRORS]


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


def user_of(authorization: str) -> str | None:
    """The `sub` of the Firebase token, without any check: this is a mock."""
    try:
        payload = authorization.removeprefix("Bearer ").split(".")[1]
        return json.loads(base64.urlsafe_b64decode(payload + "=" * (-len(payload) % 4)))["sub"]
    except (IndexError, ValueError, KeyError):
        return None


def check_history_entry(entry: dict) -> dict:
    """The main rules of the contract. Raises KeyError or ValueError."""
    required = {"recognized_at", "mode", "status", "resolved_by", "artwork"}
    if not required <= set(entry) <= required | {"origin", "itinerary_id"}:
        raise ValueError("wrong fields")
    if entry["mode"] not in ("on_site", "image_only") or entry["resolved_by"] not in ("mobile", "edge", "cloud"):
        raise ValueError("wrong mode or resolved_by")
    if entry["status"] not in ("recognized", "uncertain") or entry["artwork"]["references"] != []:
        raise ValueError("wrong status, or references not empty")
    if entry["status"] == "recognized" and entry["artwork"]["verification_status"] != "verified":
        raise ValueError("recognized without a verified card")
    origin, itinerary_id = entry.get("origin", "photo"), entry.get("itinerary_id")
    if origin not in ("photo", "itinerary") or (origin == "itinerary") != (itinerary_id is not None):
        raise ValueError("wrong origin, or itinerary_id without it")
    if origin == "itinerary":
        uuid.UUID(itinerary_id)
        if entry["status"] != "recognized" or entry["resolved_by"] != "mobile":
            raise ValueError("marked by hand, but with another status or resolved_by")
    return entry


def history_page(entries: dict[str, dict], query: dict[str, list[str]], size: int) -> dict:
    """From the most recent. The cursor is the number of entries already sent: enough for a mock."""
    start = int(query.get("cursor", ["0"])[0])
    items = [{**entry, "request_id": request_id} for request_id, entry in entries.items()]
    items.sort(key=lambda item: (item["recognized_at"], item["request_id"]), reverse=True)
    end = start + size
    return {"items": items[start:end], "next_cursor": str(end) if end < len(items) else None}


class Handler(BaseHTTPRequestHandler):
    status = 200
    delay = 0.0
    nodes = ["mock-rome"]
    history_status = 200
    page = 50
    itineraries = "all"
    photo_case = "recognized"
    photo_delay = 0.0
    busy = 0
    edge_photos: float | None = None

    # When each request is ready, and its outcome.
    searches: dict[str, tuple[float, dict]] = {}
    # Entries of each user by request_id.
    histories: dict[str, dict[str, dict]] = {}
    lock = threading.Lock()

    def do_GET(self) -> None:
        url = urlsplit(self.path)
        if url.path == "/v1/nodes":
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
        elif url.path.startswith("/v1/recognitions/"):
            request_id = url.path.rsplit("/", 1)[1]
            with self.lock:
                if request_id not in self.searches and self.edge_photos is not None:
                    self.searches[request_id] = (time.monotonic() + self.edge_photos, self.outcome(request_id, []))
            if request_id in self.searches:
                self.answer(200, self.current(request_id))
            else:
                self.fail(404)
        elif url.path == "/v1/history":
            self.history(lambda entries: self.answer(200, history_page(entries, parse_qs(url.query), self.page)))
        elif url.path.startswith("/v1/itineraries"):
            body = answer_itineraries(url.path, parse_qs(url.query), self.itineraries)
            self.fail(body) if isinstance(body, int) else self.answer(200, body)
        else:
            self.fail(404)

    def do_PUT(self) -> None:
        body = self.rfile.read(int(self.headers.get("Content-Length", 0)))

        def save(entries: dict[str, dict]) -> None:
            entry = check_history_entry(json.loads(body))
            if self.itineraries == "old":
                entry = {key: value for key, value in entry.items() if key not in ("origin", "itinerary_id")}
            entries[self.path.rsplit("/", 1)[1]] = entry
            self.answer(204, None)

        self.history(save)

    def do_DELETE(self) -> None:
        def remove(entries: dict[str, dict]) -> None:
            entries.pop(self.path.rsplit("/", 1)[1], None)
            self.answer(204, None)

        self.history(remove)

    def history(self, action: Callable[[dict[str, dict]], None]) -> None:
        user = user_of(self.headers.get("Authorization", ""))
        if self.status != 200 or self.history_status != 200:
            self.fail(self.status if self.status != 200 else self.history_status)
        elif not urlsplit(self.path).path.startswith("/v1/history"):
            self.fail(404)
        elif user is None:
            self.fail(401)
        else:
            try:
                with self.lock:
                    action(self.histories.setdefault(user, {}))
                    print(f"MOCK CLOUD this user has {len(self.histories[user])} entries", flush=True)
            except (KeyError, ValueError, TypeError) as error:
                print(f"MOCK CLOUD wrong history: {type(error).__name__} {error}", flush=True)
                self.fail(400)

    def do_POST(self) -> None:
        body = self.rfile.read(int(self.headers.get("Content-Length", 0)))
        if self.status != 200:
            self.fail(self.status)
            return
        if urlsplit(self.path).path != "/v1/recognize":
            self.fail(404)
            return
        try:
            form = read_form(self.headers["Content-Type"], body)
            metadata = check_photo_request(form)
        except (KeyError, ValueError, IndexError) as error:
            print(f"MOCK CLOUD wrong request: {type(error).__name__} {error}", flush=True)
            self.fail(400)
            return
        request_id = metadata["request_id"]
        print(
            f"MOCK CLOUD photo of {len(form['image']) // 1000} kB, {metadata['mode']}, "
            f"{len(metadata['excluded_ids'])} excluded, request {request_id}",
            flush=True,
        )
        with self.lock:
            busy, Handler.busy = Handler.busy > 0, max(0, Handler.busy - 1)
        if len(form["image"]) > MAX_PHOTO_BYTES:
            self.fail(413, "image_too_large")
        elif busy:
            self.fail(429)
        elif self.photo_case in PHOTO_ERRORS:
            self.fail(*PHOTO_ERRORS[self.photo_case])
        else:
            with self.lock:
                new = request_id not in self.searches
                if new:
                    end = time.monotonic() + self.photo_delay
                    self.searches[request_id] = (end, self.outcome(request_id, metadata["excluded_ids"]))
            if new:
                print("MOCK CLOUD new search: the real cloud would pay Gemini now", flush=True)
                time.sleep(self.photo_delay)
            result = self.current(request_id)
            self.answer(202 if result["status"] == "processing" else 200, result)

    def outcome(self, request_id: str, excluded_ids: list[str]) -> dict:
        case = self.photo_case if self.photo_case not in PHOTO_ERRORS else "unknown"
        artworks = (invented_artwork(n, verified=case == "recognized", by="cloud") for n in range(1, 100))
        artwork = next(a for a in artworks if a["artwork_id"] not in excluded_ids)
        return {
            "request_id": request_id,
            "status": case,
            "resolved_by": "cloud",
            "artwork": None if case == "unknown" else artwork,
            "reason": "mock",
            "metrics": None,
        }

    def current(self, request_id: str) -> dict:
        ready_at, outcome = self.searches[request_id]
        if time.monotonic() >= ready_at:
            return outcome
        return {**outcome, "status": "processing", "resolved_by": None, "artwork": None}

    def fail(self, status: int, code: str | None = None) -> None:
        self.answer(status, {"error": {"code": code or ERRORS[status], "message": "Answer of the MOCK cloud"}})

    def answer(self, status: int, body: dict | None) -> None:
        # The path only: the query contains the position of the user.
        token = "with a token" if self.headers.get("Authorization", "").startswith("Bearer ") else "WITHOUT token"
        detail = (body or {}).get("status", "")
        print(f"MOCK CLOUD {self.command} {urlsplit(self.path).path} {token} -> {status} {detail}".rstrip(), flush=True)
        data = b"" if body is None else json.dumps(body, ensure_ascii=False).encode()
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
    parser.add_argument("--delay", type=float, default=0, metavar="SECONDS", help="wait before the list of the nodes")
    parser.add_argument("--photo", choices=PHOTO_CASES, default="recognized", help="answer to every photo")
    parser.add_argument("--photo-delay", type=float, default=0, metavar="SECONDS", help="time of every search")
    parser.add_argument("--busy", type=int, default=0, metavar="N", help="429 to the first N photos")
    parser.add_argument("--edge-photos", type=float, metavar="SECONDS", help="act as if the edge had sent the photos")
    parser.add_argument("--history", type=int, choices=[400, 401, 503], help="answer to the history with this error")
    parser.add_argument("--history-page", type=int, default=50, metavar="N", help="entries in a page of the history")
    parser.add_argument("--itineraries", choices=CASES, default="all", help="; ".join(f"{k}: {v}" for k, v in CASES.items()))
    args = parser.parse_args()
    Handler.history_status, Handler.page = args.history or 200, args.history_page
    Handler.status, Handler.delay, Handler.nodes = args.status or 200, args.delay, args.nodes
    Handler.photo_case, Handler.photo_delay = args.photo, args.photo_delay
    Handler.busy, Handler.edge_photos = args.busy, args.edge_photos
    Handler.itineraries = args.itineraries
    print(f"MOCK CLOUD on http://localhost:{args.port}, nodes: {', '.join(args.nodes) or 'none'}. Ctrl+C to stop.", flush=True)
    print(f"MOCK CLOUD answers to the photos: {args.photo}, invented, after {args.photo_delay:g} s", flush=True)
    try:
        ThreadingHTTPServer(("127.0.0.1", args.port), Handler).serve_forever()
    except KeyboardInterrupt:
        pass


if __name__ == "__main__":
    main()
