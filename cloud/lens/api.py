import base64
import hashlib
import hmac
import json
import re
import time
from datetime import datetime
from uuid import UUID

from fastapi import Depends, FastAPI, Query, Request
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse, Response
from starlette.concurrency import run_in_threadpool
from starlette.datastructures import UploadFile
from starlette.exceptions import HTTPException
from starlette.formparsers import MultiPartException, MultiPartParser

from .core import (
    SCHEMAS,
    Problem,
    catalog,
    preferences,
    processing,
    recognize,
    register,
    snapshot,
    utc,
    validate,
)
from .sources import ERRORS, jpeg

ERROR = {
    400: ("invalid_request", "Invalid request."),
    401: ("unauthorized", "Invalid or missing credentials."),
    403: ("forbidden", "Access denied."),
    404: ("not_found", "Resource not found."),
    413: ("image_too_large", "JPEG exceeds 5000000 bytes."),
    429: ("busy", "Request limit reached."),
    503: ("unavailable", "Service temporarily unavailable."),
}


def failure(status):
    code, message = ERROR[status]
    return JSONResponse(
        {"error": {"code": code, "message": message}}, status_code=status
    )


def bearer(req: Request):
    parts = req.headers.get("authorization", "").split()
    if len(parts) != 2 or parts[0].lower() != "bearer" or not parts[1].isascii():
        raise Problem(401)
    return parts[1]


def clean(schema, data):
    if data is None:
        return
    return {k: data[k] for k in SCHEMAS[schema]["properties"] if k in data}


def entry(body):
    validate("HistoryEntry", body)
    e = clean("HistoryEntry", body)
    a = e["artwork"] = clean("Artwork", body["artwork"])
    if a["verification_status"] == "hidden" or (
        e["status"] == "recognized" and a["verification_status"] != "verified"
    ):
        raise Problem(400)
    a["location"] = clean("Point", a["location"])
    a["sources"] = [clean("Source", s) for s in a["sources"]]
    a["image"] = clean("WebImage", a["image"])
    return e


class MemoryForm(MultiPartParser):
    spool_max_size = 5_300_000


async def multipart(req):
    async def stream():
        total = 0
        async for part in req.stream():
            total += len(part)
            if total > 5_250_000:
                raise Problem(413)
            yield part

    try:
        if not req.headers.get("content-type", "").startswith("multipart/form-data"):
            raise Problem(400)
        form = await MemoryForm(
            req.headers, stream(), max_files=2, max_fields=3, max_part_size=5_000_000
        ).parse()
        try:
            im = form["image"]
            meta = form["metadata"]
            if not isinstance(im, UploadFile) or im.content_type != "image/jpeg":
                raise Problem(400)
            if isinstance(meta, UploadFile):
                meta = await meta.read()
            if len(meta) > 128000:
                raise Problem(400)
            data = validate("RecognitionMetadata", json.loads(meta))
            data["request_id"] = str(UUID(data["request_id"]))
            raw = await im.read()
            if len(raw) > 5_000_000:
                raise Problem(413)
            return data, await run_in_threadpool(jpeg, raw, 1600)
        finally:
            await form.close()
    except Problem:
        raise
    except (*ERRORS, MultiPartException):
        raise Problem(400) from None


def create(store, verify, node_hashes, engine):
    app = FastAPI(openapi_url=None, docs_url=None, redoc_url=None)

    @app.middleware("http")
    async def protect(req, call_next):
        try:
            return await call_next(req)
        except Exception as exc:
            print(
                json.dumps(
                    {
                        "severity": "ERROR",
                        "event": "dependency_failure",
                        "type": type(exc).__name__,
                    }
                ),
                flush=True,
            )
            return failure(503)

    @app.exception_handler(Problem)
    async def error(req, err):
        return failure(err.status)

    @app.exception_handler(RequestValidationError)
    async def invalid(req, err):
        return failure(400)

    @app.exception_handler(HTTPException)
    async def http_error(req, err):
        return failure(404 if err.status_code == 404 else 400)

    def user(req: Request):
        uid = verify(bearer(req))
        if not uid or "/" in uid or uid in (".", ".."):
            raise Problem(401)
        return uid

    def node(req: Request):
        hashed = hashlib.sha256(bearer(req).encode()).hexdigest()
        for key, digest in node_hashes.items():
            if hmac.compare_digest(hashed, digest):
                return key
        raise Problem(401)

    def active(cat, key):
        row = next((n for n in cat["nodes"] if n["node_id"] == key), None)
        if not row:
            raise Problem(404)
        if not row["enabled"]:
            raise Problem(403)

    @app.get("/v1/health")
    def health():
        return {"status": "ok", "api_version": "v1"}

    @app.get("/v1/nodes")
    def nodes(
        lat: float | None = Query(None, ge=-90, le=90),
        lon: float | None = Query(None, ge=-180, le=180),
        uid=Depends(user),
    ):
        if (lat is None) != (lon is None):
            raise Problem(400)
        point = None if lat is None else {"lat": lat, "lon": lon}
        # compute_level is a registration property, absent from the public Node schema.
        rows = [clean("Node", n) for n in preferences(catalog(store)["nodes"], point)]
        for n in rows:
            n["last_seen"] = (store.get("beats/" + n["node_id"]) or {}).get("last_seen")
        return {"nodes": rows}

    @app.put("/v1/nodes/{node_id}", status_code=204)
    def register_node(node_id: str, body: dict, key=Depends(node)):
        validate("NodeId", node_id)
        if key != node_id:
            raise Problem(403)
        register(store, key, body)
        return Response(status_code=204)

    @app.post("/v1/nodes/{node_id}/sync")
    def sync(node_id: str, body: dict, key=Depends(node)):
        if key != node_id:
            raise Problem(403)
        validate("SyncRequest", body)
        cat = catalog(store)
        active(cat, key)
        version = cat["versions"][key]
        same = body["applied_version"] == version
        store.put(
            "beats/" + key,
            dict(last_seen=utc(), applied_version=body["applied_version"]),
        )
        return dict(
            node_id=key,
            unchanged=same,
            catalog_version=version,
            artworks=[] if same else snapshot(cat, key),
        )

    @app.get("/v1/assets/{image_id}")
    def asset(image_id: str, key=Depends(node)):
        cat = catalog(store)
        active(cat, key)
        for a in snapshot(cat, key):
            for ref in a["references"]:
                if ref["image_id"] != image_id:
                    continue
                raw = store.download(image_id)
                if hashlib.sha256(raw).hexdigest() != ref["sha256"]:
                    raise Problem(503)
                return Response(raw, media_type="image/jpeg")
        if any(
            ref["image_id"] == image_id
            for a in cat["items"].values()
            if a["verification_status"] == "verified"
            for ref in a["references"]
        ):
            raise Problem(403)
        raise Problem(404)

    @app.post("/v1/recognize")
    async def infer(req: Request, uid=Depends(user)):
        data, photo = await multipart(req)
        status, result = await run_in_threadpool(
            recognize, store, engine, uid, data, photo
        )
        return JSONResponse(result, status_code=status)

    @app.get("/v1/recognitions/{request_id}")
    def state(request_id: UUID, uid=Depends(user)):
        old = store.get(f"users/{uid}/recognitions/{request_id}")
        if not old:
            raise Problem(404)
        if "result" in old:
            return old["result"]
        if old.get("until", 0) <= time.time():
            raise Problem(503)
        return processing(str(request_id))

    @app.put("/v1/history/{request_id}", status_code=204)
    def save(request_id: UUID, body: dict, uid=Depends(user)):
        row = entry(body)
        ts = datetime.fromisoformat(row["recognized_at"]).isoformat(
            timespec="microseconds"
        )
        store.put(
            f"users/{uid}/history/{request_id}",
            dict(**row, request_id=str(request_id), sort=ts + "_" + str(request_id)),
        )
        return Response(status_code=204)

    @app.delete("/v1/history/{request_id}", status_code=204)
    def delete(request_id: UUID, uid=Depends(user)):
        store.put(f"users/{uid}/history/{request_id}", None)
        return Response(status_code=204)

    @app.get("/v1/history")
    def history(
        limit: int = Query(50, ge=1), cursor: str | None = None, uid=Depends(user)
    ):
        after = None
        if cursor is not None:
            try:
                after = base64.b64decode(cursor, altchars=b"-_", validate=True).decode()
                if not re.fullmatch(r"[0-9T:+.\-]{32}_[a-f0-9\-]{36}", after):
                    raise ValueError
            except ValueError:
                raise Problem(400) from None
        rows = store.history(uid, after, limit + 1)
        next_cursor = (
            base64.urlsafe_b64encode(rows[limit - 1]["sort"].encode()).decode()
            if len(rows) > limit
            else None
        )
        for row in rows:
            row.pop("sort")
        return dict(items=rows[:limit], next_cursor=next_cursor)

    return app
