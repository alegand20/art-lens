#!/usr/bin/env python3
"""MOCK edge node, to develop the app before the real one is ready. It only needs Python.

It answers as in the API contract. It only logs whether a token is there: it never checks nor prints it. Its node_id is `mock-rome`.
The app finds it through the mock cloud, tools/mock_cloud.py.

- `GET /v1/artworks`: the catalogue of tools/mock_catalog.json.
- `GET /v1/itineraries` and `GET /v1/itineraries/{itinerary_id}`: the invented itineraries of tools/mock_itineraries.py.
- `POST /v1/recognize`: it checks the request but never looks at the photo. The artworks in the answer are INVENTED.
  Every answer has the header `X-Mock-Edge`, so the app can say it.

    python3 tools/mock_edge.py                            normal answers
    python3 tools/mock_edge.py --photo unknown            another answer to the photos, see PHOTO_CASES
    python3 tools/mock_edge.py --photo-delay 10           it answers to the photos after 10 seconds
    python3 tools/mock_edge.py --max-artworks 1           it sends fewer artworks than the ones nearby, as in a museum
    python3 tools/mock_edge.py --status 503               always an error, also 401 and 429
    python3 tools/mock_edge.py --embedding-version other  catalogue made with another model
    python3 tools/mock_edge.py --itineraries old          it does not know the itineraries, also none, list-only...
    python3 tools/mock_edge.py --node mock-rome-2 --port 8001   a second node, see NODES of the mock cloud

Then, with the phone connected: adb reverse tcp:8000 tcp:8000
"""

import argparse
import json
import select
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qs, urlsplit

from mock_itineraries import CASES, answer_itineraries, distance_m

CATALOG = json.loads((Path(__file__).resolve().parent / "mock_catalog.json").read_text("utf-8"))
ERRORS = {400: "invalid_request", 401: "unauthorized", 404: "not_found", 429: "busy", 503: "unavailable"}
MAX_PHOTO_BYTES = 5_000_000

# Answers to the photos that are errors: status and code of the API contract.
PHOTO_ERRORS = {
    "unauthorized": (401, "unauthorized"),
    "too_large": (413, "image_too_large"),
    "busy": (429, "busy"),
    "unavailable": (503, "unavailable"),
    "cloud_unavailable": (503, "cloud_unavailable"),
    "cloud_timeout": (503, "cloud_timeout"),
}
# The last two are the answers of a broken edge: the app must refuse them.
PHOTO_CASES = ["recognized", "uncertain", "unknown", "processing", *PHOTO_ERRORS, "other_request", "not_json"]


def invented_artwork(number: int, verified: bool, by: str = "edge") -> dict:
    return {
        "artwork_id": f"art:00000000-0000-4000-8000-{number:012d}",
        "name": f"Opera inventata {number}" + (" dal cloud" if by == "cloud" else ""),
        "description": f"Risposta finta ({by}): nessuno ha guardato la foto." if verified else None,
        "type": "other",
        "location": None,
        "verification_status": "verified" if verified else "pending",
        "sources": [{"url": "https://example.org/mock", "title": "Fonte inventata"}] if verified else [],
        "image": None,
        "node_id": None,
        "revision": 1,
        "references": [],
    }


def read_form(content_type: str, body: bytes) -> dict[str, bytes]:
    """Parts of a multipart body by name. Raises ValueError or KeyError when it is not one."""
    boundary = b"--" + content_type.split("boundary=")[1].strip('"').encode()
    parts = {}
    for part in body.split(boundary)[1:-1]:
        head, content = part.split(b"\r\n\r\n", 1)
        parts[head.split(b'name="', 1)[1].split(b'"', 1)[0].decode()] = content.removesuffix(b"\r\n")
    return parts


def check_photo_request(form: dict[str, bytes]) -> dict:
    """Metadata of a request that follows the contract. Raises ValueError or KeyError."""
    image, metadata = form["image"], json.loads(form["metadata"])
    if not image.startswith(b"\xff\xd8"):
        raise ValueError("not a JPEG")
    if b"Exif\x00" in image[:65536]:
        raise ValueError("the JPEG contains hidden data")
    if metadata["mode"] not in ("on_site", "image_only") or not metadata["request_id"] or not metadata["captured_at"]:
        raise ValueError("wrong metadata")
    if (metadata["mode"] == "on_site") != (metadata["location"] is not None):
        raise ValueError("the position must be there only for on_site")
    return metadata


def nearby(query: dict[str, list[str]], node_id: str, embedding_version: str, max_artworks: int) -> dict:
    """Raises KeyError or ValueError when a parameter is missing or wrong."""
    lat, lon = float(query["lat"][0]), float(query["lon"][0])
    radius_m, limit = float(query.get("radius_m", ["300"])[0]), int(query.get("limit", ["50"])[0])
    if not (-90 <= lat <= 90 and -180 <= lon <= 180 and radius_m > 0 and limit >= 1):
        raise ValueError("parameter out of range")
    found = sorted((distance_m(lat, lon, artwork["location"]), i) for i, artwork in enumerate(CATALOG["artworks"]))
    found = [CATALOG["artworks"][i] for distance, i in found if distance <= radius_m]
    return {
        "node_id": node_id,
        "catalog_version": 1,
        "embedding_version": embedding_version,
        "total_in_radius": len(found),
        "artworks": found[: min(limit, max_artworks)],
    }


class Handler(BaseHTTPRequestHandler):
    status = 200
    node_id = "mock-rome"
    embedding_version = CATALOG["embedding_version"]
    max_artworks = 50
    photo_case = "recognized"
    photo_delay = 0.0
    itineraries = "all"

    def do_GET(self) -> None:
        url = urlsplit(self.path)
        if self.status != 200:
            self.fail(self.status)
        elif url.path == "/v1/health":
            self.answer(200, {"status": "ok", "api_version": "v1"})
        elif url.path == "/v1/artworks":
            try:
                self.answer(200, nearby(parse_qs(url.query), self.node_id, self.embedding_version, self.max_artworks))
            except (KeyError, ValueError):
                self.fail(400)
        elif url.path.startswith("/v1/itineraries"):
            # The itineraries are all in Rome: a node has only the ones of its area.
            case = "none" if self.node_id == "mock-new-york" and self.itineraries == "all" else self.itineraries
            body = answer_itineraries(url.path, parse_qs(url.query), case)
            self.fail(body) if isinstance(body, int) else self.answer(200, body)
        else:
            self.fail(404)

    def do_POST(self) -> None:
        body = self.rfile.read(int(self.headers.get("Content-Length", 0)))
        if self.status != 200:
            self.fail(self.status)
        elif urlsplit(self.path).path != "/v1/recognize":
            self.fail(404)
        else:
            try:
                form = read_form(self.headers["Content-Type"], body)
                metadata = check_photo_request(form)
            except (KeyError, ValueError, IndexError) as error:
                print(f"MOCK EDGE wrong request: {type(error).__name__} {error}", flush=True)
                self.fail(400)
                return
            print(
                f"MOCK EDGE photo of {len(form['image']) // 1000} kB, {metadata['mode']}, "
                f"{len(metadata['candidate_ids'])} candidates, {len(metadata['excluded_ids'])} excluded, "
                f"heading {metadata['heading_deg']}, first candidate {next(iter(metadata['candidate_ids']), None)}, "
                f"request {metadata['request_id']}",
                flush=True,
            )
            if len(form["image"]) > MAX_PHOTO_BYTES:
                self.fail(413, "image_too_large")
            elif self.client_left(self.photo_delay):
                print("MOCK EDGE the app closed the connection: a real edge would not call the cloud", flush=True)
                self.close_connection = True
            else:
                self.answer_photo(metadata)

    def answer_photo(self, metadata: dict) -> None:
        case = self.photo_case
        if case in PHOTO_ERRORS:
            self.fail(*PHOTO_ERRORS[case])
            return
        if case == "not_json":
            self.answer(200, "<html>not the edge</html>")
            return
        numbers = (n for n in range(1, 100) if invented_artwork(n, True)["artwork_id"] not in metadata["excluded_ids"])
        found = case in ("recognized", "uncertain", "other_request")
        result = {
            "request_id": "00000000-0000-4000-8000-000000000000" if case == "other_request" else metadata["request_id"],
            "status": "recognized" if case == "other_request" else case,
            "resolved_by": None if case == "processing" else "edge",
            "artwork": invented_artwork(next(numbers), verified=case != "uncertain") if found else None,
            "reason": "mock",
            "metrics": None,
        }
        self.answer(202 if case == "processing" else 200, result)

    def client_left(self, seconds: float) -> bool:
        """Waits like a slow edge. True when the app closes the connection in the meantime."""
        end = time.monotonic() + seconds
        while (left := end - time.monotonic()) > 0:
            if select.select([self.connection], [], [], min(left, 0.5))[0]:
                return True
        return False

    def fail(self, status: int, code: str | None = None) -> None:
        self.answer(status, {"error": {"code": code or ERRORS[status], "message": "Answer of the MOCK edge"}})

    def answer(self, status: int, body: dict | str) -> None:
        data = (body if isinstance(body, str) else json.dumps(body, ensure_ascii=False)).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.send_header("X-Mock-Edge", "true")
        self.end_headers()
        self.wfile.write(data)
        # The path only: the query contains the position of the user.
        token = "with a token" if self.headers.get("Authorization", "").startswith("Bearer ") else "WITHOUT token"
        print(f"MOCK EDGE {urlsplit(self.path).path} {token} -> {status}, {len(data)} bytes", flush=True)

    def log_message(self, *args: object) -> None:
        """The default log would print the position."""


def main() -> None:
    parser = argparse.ArgumentParser(description="MOCK edge node for the development of the app")
    parser.add_argument("--port", type=int, default=8000)
    parser.add_argument("--node", default="mock-rome", choices=["mock-rome", "mock-rome-2", "mock-new-york"], help="its node_id")
    parser.add_argument("--status", type=int, choices=[401, 429, 503], help="always answer with this error")
    parser.add_argument("--photo", choices=PHOTO_CASES, default="recognized", help="answer to every photo")
    parser.add_argument("--photo-delay", type=float, default=0, metavar="SECONDS", help="wait before that answer")
    parser.add_argument("--embedding-version", default=CATALOG["embedding_version"])
    parser.add_argument("--max-artworks", type=int, default=50, metavar="N", help="artworks sent at most")
    parser.add_argument("--itineraries", choices=CASES, default="all", help="; ".join(f"{k}: {v}" for k, v in CASES.items()))
    args = parser.parse_args()
    Handler.status, Handler.node_id = args.status or 200, args.node
    Handler.embedding_version, Handler.max_artworks = args.embedding_version, args.max_artworks
    Handler.photo_case, Handler.photo_delay = args.photo, args.photo_delay
    Handler.itineraries = args.itineraries
    print(f"MOCK EDGE {args.node} on http://localhost:{args.port}, {len(CATALOG['artworks'])} artworks. Ctrl+C to stop.", flush=True)
    print(f"MOCK EDGE answers to the photos: {args.photo}, invented, after {args.photo_delay:g} s", flush=True)
    try:
        ThreadingHTTPServer(("127.0.0.1", args.port), Handler).serve_forever()
    except KeyboardInterrupt:
        pass


if __name__ == "__main__":
    main()
