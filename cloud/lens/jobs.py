"""One shared catalog job for all nodes. No timers or background threads in the API."""

import hashlib
import json
import time
from uuid import uuid4

from . import itineraries
from .core import catalog, covers, snapshot

STATE = "system/population"
# Bound retries, including a lost response from jobs.run or a crashed worker.
START_WINDOW = 300
WORKER_WINDOW = 2100  # longer than the 1800 s Cloud Run task timeout
MAX_ATTEMPTS = 2


def candidates(cat, node, ids):
    """Include reviewed stops that cannot enter a recognition snapshot yet."""
    for key, card in sorted(cat["items"].items()):
        if (
            key.startswith("wd:")
            and card["verification_status"] == "verified"
            and len(card["references"]) < 3
            and (card["references"] or key in ids)
            and covers(node, card["location"])
        ):
            yield card


def work(cat, minimum, ids=()):
    """Stable units, independent of expiring URLs, heartbeat and compute level."""
    units = set()
    for node in cat["nodes"]:
        if not node["enabled"]:
            continue
        cards = snapshot(cat, node["node_id"])
        if len(cards) < minimum:
            point = node["center"]
            area = [
                float(point["lat"]),
                float(point["lon"]),
                float(node["radius_m"]),
                minimum,
            ]
            units.add(hashlib.sha256(json.dumps(area).encode()).hexdigest())
        units.update(a["artwork_id"] for a in candidates(cat, node, ids))
    return sorted(units)


def launch(job):
    """Ask Cloud Run to start the existing job, without waiting for its execution."""
    import google.auth
    from google.auth.transport.requests import AuthorizedSession

    credentials, _ = google.auth.default(
        scopes=["https://www.googleapis.com/auth/cloud-platform"]
    )
    with AuthorizedSession(credentials, max_refresh_attempts=0) as session:
        response = session.post(
            f"https://run.googleapis.com/v2/{job}:run",
            json={},
            timeout=(2, 3),
            allow_redirects=False,
        )
        response.raise_for_status()
        operation = response.json()
        if not operation.get("name") or operation.get("error"):
            raise ValueError("Job start refused")


def schedule(store, cat, minimum, start):
    """Reserve in a transaction. The external side effect must stay outside the callback."""
    # Avoid an extra document read at each heartbeat once the catalogue is full.
    empty = any(
        a["verification_status"] == "verified"
        and not a["references"]
        and a["location"] is not None
        for a in cat["items"].values()
    )
    units = work(cat, minimum, itineraries.installed(store) if empty else ())
    if not units:
        return

    def reserve(old):
        old = old or {}
        if old.get("until", 0) > time.time() or not set(units).difference(
            old.get("handled", [])
        ):
            return None, False
        attempts = old.get("attempts", 0) if units == old.get("requested") else 0
        if attempts >= MAX_ATTEMPTS:
            return None, False
        return {
            "requested": units,
            "attempts": attempts + 1,
            "until": time.time() + START_WINDOW,
        }, True

    if store.atomic(STATE, reserve):
        start()
        print(
            json.dumps({"event": "population_requested", "units": len(units)}),
            flush=True,
        )


def run_job(store, minimum, populate, **kwargs):
    """Manual runs are allowed even after a partial result. Only one worker at a time."""
    ticket = uuid4().hex

    def acquire(old):
        old = old or {}
        if old.get("running") and old["until"] > time.time():
            return None, False
        return dict(old, running=ticket, until=time.time() + WORKER_WINDOW), True

    if not store.atomic(STATE, acquire):
        print(json.dumps({"event": "population_already_running"}), flush=True)
        return {}
    success = False
    units = []
    try:
        units = work(catalog(store), minimum, itineraries.installed(store))
        report = populate(store, minimum, **kwargs)
        success = not any("error" in row for row in report.values())
        remaining = work(catalog(store), minimum, itineraries.installed(store))
        # Work added while the job was running must not be marked as handled.
        units = sorted(set(units).intersection(remaining))
        if remaining:
            print(
                json.dumps({"event": "population_incomplete", "units": len(remaining)}),
                flush=True,
            )
        return report
    finally:

        def finish(old):
            if not old or old.get("running") != ticket:
                return None, None
            if success:
                return {"handled": units}, None
            old.pop("running")
            old["until"] = time.time() + START_WINDOW
            return old, None

        store.atomic(STATE, finish)
        print(
            json.dumps({"event": "population_finished", "success": success}), flush=True
        )
