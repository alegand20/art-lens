"""Contract validation and shared state. All callbacks passed to atomic may run again."""

import copy
import hashlib
import json
import math
import threading
import time
from datetime import datetime, timezone
from pathlib import Path
from uuid import uuid4

import yaml
from jsonschema import Draft202012Validator, FormatChecker

BASE = Path(__file__).resolve().parents[2] / "contracts"
SPEC = yaml.safe_load((BASE / "openapi.yaml").read_text())
SCHEMAS = SPEC["components"]["schemas"]
VALIDATORS = {
    k: Draft202012Validator(
        {"components": SPEC["components"], "$ref": "#/components/schemas/" + k},
        format_checker=FormatChecker(),
    )
    for k in SCHEMAS
}
CATALOG = "system/catalog"
ITINERARIES = "system/itineraries"


class InferenceTimeout(Exception):
    """The provider may have accepted the request even if the answer was lost."""


class Problem(Exception):
    def __init__(self, status):
        self.status = status


def validate(kind, data):
    try:
        json.dumps(data, allow_nan=False)
    except (ValueError, TypeError):
        raise Problem(400) from None
    if not VALIDATORS[kind].is_valid(data):
        raise Problem(400)
    return data


def utc():
    return (
        datetime.now(timezone.utc)
        .isoformat(timespec="microseconds")
        .replace("+00:00", "Z")
    )


class Memory:
    def __init__(self):
        self.data = {}
        self.assets = {}
        self.lock = threading.RLock()

    def get(self, key):
        with self.lock:
            return copy.deepcopy(self.data.get(key))

    def put(self, key, value):
        with self.lock:
            if value is None:
                self.data.pop(key, None)
            else:
                self.data[key] = copy.deepcopy(value)

    def atomic(self, key, fn, *, read_catalog=False):
        with self.lock:
            old = self.get(key)
            value, result = fn(old, catalog(self)) if read_catalog else fn(old)
            if value is not None:
                self.put(key, value)
            return result

    def history(self, uid, after, limit):
        with self.lock:
            items = [
                d
                for k, d in self.data.items()
                if k.startswith(f"users/{uid}/history/")
                and (after is None or d["sort"] < after)
            ]
            return copy.deepcopy(
                sorted(items, key=lambda d: d["sort"], reverse=True)[:limit]
            )

    def upload(self, key, raw):
        self.assets[key] = raw

    def download(self, key):
        return self.assets[key]


class Firestore:
    def __init__(self, project, bucket):
        from google.cloud import firestore, storage

        # Queue local writers of shared documents. Firestore transactions
        # still coordinate independent instances, including the population job.
        self._locks = {
            key: threading.Lock() for key in (CATALOG, ITINERARIES, "system/gemini")
        }
        self.db = firestore.Client(project=project)
        self.bucket = storage.Client(project=project).bucket(bucket)

    def get(self, key):
        return self.db.document(key).get(timeout=5).to_dict()

    def put(self, key, value):
        doc = self.db.document(key)
        if value is None:
            doc.delete(timeout=5)
        else:
            doc.set(value, timeout=5)

    def atomic(self, key, fn, *, read_catalog=False):
        from google.cloud import firestore

        doc = self.db.document(key)

        @firestore.transactional
        def apply(tx):
            old = doc.get(transaction=tx, timeout=5).to_dict()
            if read_catalog:
                cat = self.db.document(CATALOG).get(transaction=tx, timeout=5).to_dict()
                value, result = fn(old, cat or empty_catalog())
            else:
                value, result = fn(old)
            if value is not None:
                tx.set(doc, value)
            return result

        if key in self._locks:
            with self._locks[key]:
                return apply(self.db.transaction())
        return apply(self.db.transaction())

    def history(self, uid, after, limit):
        q = self.db.collection(f"users/{uid}/history").order_by(
            "sort", direction="DESCENDING"
        )
        if after is not None:
            q = q.start_after({"sort": after})
        return [s.to_dict() for s in q.limit(limit).stream(timeout=5)]

    def upload(self, key, raw):
        from google.api_core.exceptions import PreconditionFailed

        try:
            self.bucket.blob("references/" + key).upload_from_string(
                raw,
                content_type="image/jpeg",
                if_generation_match=0,
                timeout=6,
                retry=None,
            )
        except PreconditionFailed:
            pass

    def download(self, key):
        return self.bucket.blob("references/" + key).download_as_bytes(
            timeout=6, retry=None
        )


def distance(a, b):
    lat1, lat2 = map(math.radians, [a["lat"], b["lat"]])
    delta = math.radians(b["lon"] - a["lon"])
    h = (
        math.sin((lat2 - lat1) / 2) ** 2
        + math.cos(lat1) * math.cos(lat2) * math.sin(delta / 2) ** 2
    )
    return 12742000 * math.asin(math.sqrt(min(h, 1)))


def covers(node, point):
    return point is not None and distance(point, node["center"]) <= node["radius_m"]


def owner(point, nodes):
    """Informational only. The nearest centre wins regardless of compute level."""
    options = [
        (distance(point, n["center"]), n["node_id"])
        for n in nodes
        if n["enabled"] and covers(n, point)
    ]
    return min(options, default=(None, None))[1]


def preferences(nodes, point):
    if point is None:
        return nodes

    def order(n):
        d = distance(point, n["center"])
        local = d <= n["radius_m"]
        return (not local, -n.get("compute_level", 1) if local else 0, d, n["node_id"])

    return sorted((n for n in nodes if n["enabled"]), key=order)


def snapshot(cat, node):
    row = next((n for n in cat.get("nodes", []) if n["node_id"] == node), None)
    if not row or not row["enabled"]:
        return []
    return [
        a
        for _, a in sorted(cat["items"].items())
        if a["verification_status"] == "verified"
        and a["references"]
        and covers(row, a["location"])
    ]


def empty_catalog():
    return {"items": {}, "nodes": [], "versions": {}}


def catalog(store):
    return store.get(CATALOG) or empty_catalog()


def _identity_sources(item):
    # Different works in one building can cite the same venue coordinates.
    return {
        s["url"]
        for s in item["sources"]
        if not (
            s["url"].startswith("https://www.wikidata.org/wiki/Q")
            and s["url"].endswith("#P625")
        )
    }


def duplicate(item, existing):
    for old in existing:
        if old["artwork_id"] == item["artwork_id"]:
            return True
        if {r["sha256"] for r in old["references"]} & {
            r["sha256"] for r in item["references"]
        }:
            return True
        if _identity_sources(old) & _identity_sources(item):
            return True
        if (
            old["name"].casefold() == item["name"].casefold()
            and old["location"]
            and item["location"]
            and distance(old["location"], item["location"]) < 25
        ):
            return True
    return False


def register(store, key, body):
    validate("NodeId", key)
    validate("NodeRegistration", body)
    # Never accept enabled, last_seen or catalogue data from an edge.
    data = {field: body[field] for field in SCHEMAS["NodeRegistration"]["required"]}
    data["center"] = {field: body["center"][field] for field in ("lat", "lon")}
    return publish(store, registration=dict(data, node_id=key))


def check_references(items):
    # Asset IDs address a single global bucket, including before node registration.
    ids, digests = set(), set()
    for item in items:
        if len(item["references"]) > 4:
            raise Problem(400)
        for ref in item["references"]:
            validate("CloudReference", ref)
            key = ref["image_id"]
            if (
                key in ids
                or ref["sha256"] in digests
                or ref["asset_path"] != "/v1/assets/" + key
            ):
                raise Problem(400)
            ids.add(key)
            digests.add(ref["sha256"])


def sync_response(cat, key, applied):
    version = cat["versions"][key]
    same = applied == version
    artworks = [] if same else snapshot(cat, key)
    check_references(artworks)
    return validate(
        "SyncResponse",
        {
            "node_id": key,
            "unchanged": same,
            "catalog_version": version,
            "artworks": artworks,
        },
    )


def publish(
    store,
    items=(),
    nodes=None,
    *,
    admin=False,
    registration=None,
    enrich=False,
    locate=False,
    insert_only=False,
):
    """Single small, consistent manifest for the exam. Keep assets in a separate bucket."""

    items = list(items)
    if len({a["artwork_id"] for a in items}) != len(items):
        raise Problem(400)

    def update(old):
        cat = copy.deepcopy(old or empty_catalog())
        if nodes is not None:
            cat["nodes"] = [validate("Node", n) for n in nodes]
        if registration is not None:
            row = next(
                (n for n in cat["nodes"] if n["node_id"] == registration["node_id"]),
                None,
            )
            if row is None:
                row = {"enabled": True, "last_seen": None}
                cat["nodes"].append(row)
            row.update(registration)
            validate("Node", row)
        for a in items:
            key = a["artwork_id"]
            prev = cat["items"].get(key)
            if insert_only and prev:
                continue
            if locate or enrich:
                # A concurrent change or moderation wins. Retry on the next job.
                if (
                    not prev
                    or prev["revision"] != a["revision"]
                    or prev["verification_status"] != "verified"
                ):
                    continue
                if locate:
                    if prev["location"] is not None or a["location"] is None:
                        continue
                    a = dict(prev, location=a["location"], sources=a["sources"])
                else:
                    a = dict(
                        prev,
                        references=a["references"],
                        image=prev["image"] or a["image"],
                    )
            if not prev and not admin and duplicate(a, cat["items"].values()):
                continue
            if (
                prev
                and not admin
                and not enrich
                and not locate
                and (prev["verification_status"] == "hidden" or prev["references"])
            ):
                continue
            cat["items"][key] = copy.deepcopy(validate("Artwork", a))
        if cat == old:
            return None, cat
        check_references(cat["items"].values())
        for key, a in cat["items"].items():
            a["node_id"] = owner(a["location"], cat["nodes"])
            prev = (old or {}).get("items", {}).get(key)
            if prev:
                a["revision"] = prev["revision"]
                if a != prev:
                    a["revision"] += 1
        for n in cat["nodes"]:
            key = n["node_id"]
            version = cat["versions"].setdefault(key, 0)
            if snapshot(cat, key) != snapshot(old or {"items": {}}, key):
                cat["versions"][key] = version + 1
                sync_response(cat, key, None)
        if len(json.dumps(cat).encode()) > 750000:
            raise Problem(503)
        return (None if cat == old else cat), cat

    return store.atomic(CATALOG, update)


def seed(store, root, nodes=None, *, selection=None):
    from io import BytesIO

    from PIL import Image

    items = [
        validate("Artwork", json.loads(p.read_text()))
        for p in sorted(root.glob("Q*.json"))
    ]
    if len({a["artwork_id"] for a in items}) != len(items):
        raise ValueError("Duplicate artwork")
    if selection is not None:
        from .sources import filename

        if any(
            a["description"]
            != selection.get(a["artwork_id"][3:], {}).get("description")
            for a in items
        ):
            raise ValueError("Stale seed descriptions. Run python -m lens.seed")
        if any(
            a["name"] != selection.get(a["artwork_id"][3:], {}).get("name")
            for a in items
        ):
            raise ValueError("Stale seed names. Run python -m lens.seed")
        if {a["artwork_id"]: [filename(r) for r in a["references"]] for a in items} != {
            "wd:" + qid: row["files"] for qid, row in selection.items()
        }:
            raise ValueError("Incomplete or stale catalog. Run python -m lens.seed")
    check_references(items)
    assets = {}
    for a in items:
        for r in a["references"]:
            raw = (root / (r["image_id"] + ".jpg")).read_bytes()
            if (
                hashlib.sha256(raw).hexdigest() != r["sha256"]
                or r["image_id"] != r["sha256"]
            ):
                raise ValueError("Invalid asset")
            with Image.open(BytesIO(raw), formats=["JPEG"]) as image:
                image.load()
            assets[r["image_id"]] = raw
    for key, raw in assets.items():
        store.upload(key, raw)
    return publish(store, items, nodes, admin=True)


def reserve(store, max_calls):
    def allocate(old):
        used = (old or {}).get("used", 0)
        if used >= max_calls:
            raise Problem(429)
        return {"used": used + 1, "updated_at": utc()}, used + 1

    return store.atomic("system/gemini", allocate)


def processing(rid):
    return dict(status="processing", resolved_by=None, request_id=rid, artwork=None)


def recognize(store, engine, uid, metadata, photo):
    rid = metadata["request_id"]
    key = f"users/{uid}/recognitions/{rid}"
    ticket = uuid4().hex

    def claim(old):
        if old and "result" in old:
            return None, (200, old["result"])
        if old and old["until"] > time.time():
            if old.get("timeout"):
                raise Problem(503)
            return None, (202, processing(rid))
        return {"ticket": ticket, "until": time.time() + 120}, None

    cached = store.atomic(key, claim)
    if cached:
        return cached
    started = time.monotonic()
    try:
        status, art, reason = engine(metadata, photo, store)
        if art and art["artwork_id"] in metadata.get("excluded_ids", []):
            status, art, reason = "unknown", None, "excluded"
        ms = round((time.monotonic() - started) * 1000)
        result = validate(
            "RecognitionResult",
            dict(
                status=status,
                artwork=art,
                resolved_by="cloud",
                request_id=rid,
                reason=reason,
                metrics={"cloud_ms": ms},
            ),
        )
        print(
            json.dumps(
                dict(event="recognition", request_id=rid, status=status, cloud_ms=ms)
            ),
            flush=True,
        )
    except Exception as error:
        timeout = isinstance(error, InferenceTimeout)
        store.atomic(
            key,
            lambda old: (
                ({"until": old["until"], "timeout": True} if timeout else {"until": 0})
                if old and old.get("ticket") == ticket
                else None,
                None,
            ),
        )
        if timeout:
            raise Problem(503) from error
        raise

    def complete(old):
        if not old or old.get("ticket") != ticket:
            raise Problem(503)
        return {"result": result}, (200, result)

    return store.atomic(key, complete)
