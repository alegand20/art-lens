"""Loopback HTTP benchmark. Use ./prova.sh --benchmark on a fresh demo instance."""

import json
from concurrent.futures import ThreadPoolExecutor
from math import ceil
from statistics import mean
from time import perf_counter
from uuid import uuid4

import httpx

from .demo import fixture
from .seed import ROOT


def measure(client, operation, workers, count=40):
    def once(_):
        request, expected = operation()
        size = len(request.read())
        start = perf_counter()
        response = client.send(request)
        ms = 1000 * (perf_counter() - start)
        response.raise_for_status()
        assert expected(response.json())
        return ms, size, len(response.content)

    once(None)  # warm-up excluded
    with ThreadPoolExecutor(workers) as pool:
        results = list(pool.map(once, range(count)))
    times, sent, received = zip(*results, strict=True)
    return {
        "workers": workers,
        "requests": count,
        "mean_ms": round(mean(times), 2),
        "p95_ms": round(sorted(times)[ceil(count * 0.95) - 1], 2),
        "request_bytes": sum(sent),
        "response_bytes": sum(received),
    }


def run():
    demo = {"Authorization": "Bearer demo-user"}
    auth = {"Authorization": "Bearer demo-node"}
    meta = fixture("recognize_metadata_image_only")
    image = (ROOT.parent / "postman.jpg").read_bytes()
    with httpx.Client(
        base_url="http://127.0.0.1:8137/v1/", headers=demo, trust_env=False, timeout=15
    ) as c:
        assert c.get("nodes").raise_for_status().json()["nodes"] == []
        row = fixture("nodes")["nodes"][0]
        node = {k: row[k] for k in ("center", "radius_m", "base_url")}
        node["compute_level"] = 1
        c.put("nodes/rome", headers=auth, json=node).raise_for_status()
        sync_url = "nodes/rome/sync"
        initial = c.post(
            sync_url, headers=auth, json={"applied_version": None}
        ).raise_for_status()
        manifest = initial.json()
        assert len(manifest["artworks"]) == 20
        version = manifest["catalog_version"]

        def recognize():
            rid = str(uuid4())
            files = {
                "image": ("test.jpg", image, "image/jpeg"),
                "metadata": (
                    None,
                    json.dumps(dict(meta, request_id=rid)),
                    "application/json",
                ),
            }
            return c.build_request(
                "POST", "recognize", files=files
            ), lambda d: d["request_id"] == rid and d["reason"] == "synthetic_fixture"

        def heartbeat():
            return c.build_request(
                "POST", sync_url, headers=auth, json={"applied_version": version}
            ), lambda d: d["unchanged"] and not d["artworks"]

        def nodes():
            return c.build_request(
                "GET", "nodes", params=node["center"]
            ), lambda d: d["nodes"][0]["node_id"] == "rome"

        result = {
            "mode": "synthetic_loopback",
            "gemini_calls": 0,
            "jpeg_bytes": len(image),
            "full_manifest_bytes": len(initial.content),
        }
        for op in (nodes, heartbeat, recognize):
            result[op.__name__] = [measure(c, op, w) for w in (1, 4, 8)]
        print(json.dumps(result, indent=2))


if __name__ == "__main__":
    run()
