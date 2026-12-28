"""Loopback HTTP demo, only against a fresh synthetic discovery instance."""

import hashlib
import json
from time import perf_counter
from uuid import uuid4

import httpx

from .core import validate
from .demo import fixture
from .seed import ROME, ROOT


def run():
    base = "http://127.0.0.1:8137/v1"
    user = {"Authorization": "Bearer demo-user"}
    node = {"Authorization": "Bearer demo-node"}
    backup = {"Authorization": "Bearer demo-backup"}
    remote = {"Authorization": "Bearer demo-asia"}
    summary = {"mode": "synthetic_discovery", "gemini_calls": 0, "jpeg_bytes": 0}
    with httpx.Client(base_url=base, headers=user, trust_env=False, timeout=10) as c:

        def body(response, kind):
            response.raise_for_status()
            return validate(kind, response.json())

        def sync(version):
            return body(
                c.post(
                    "nodes/rome/sync", headers=node, json={"applied_version": version}
                ),
                "SyncResponse",
            )

        body(c.get("health"), "Health")
        assert c.get("nodes").json() == {"nodes": []}
        assert (
            c.post(
                "nodes/rome/sync", headers=node, json={"applied_version": None}
            ).status_code
            == 404
        )
        rome = fixture("nodes")["nodes"][0]
        area = {k: rome[k] for k in ("center", "radius_m", "base_url")}
        for name, auth, data in [
            ("rome", node, dict(area, compute_level=1)),
            (
                "rome-2",
                backup,
                dict(area, compute_level=2, base_url="https://edge-rome-2.example.org"),
            ),
            ("singapore", remote, fixture("node_registration")),
        ]:
            assert c.put("nodes/" + name, headers=auth, json=data).status_code == 204
        ordered = body(c.get("nodes", params=area["center"]), "NodeList")
        summary["ordered_nodes"] = [n["node_id"] for n in ordered["nodes"]]
        assert summary["ordered_nodes"] == ["rome-2", "rome", "singapore"]

        def replica(name, auth, version):
            return body(
                c.post(
                    "nodes/" + name + "/sync",
                    headers=auth,
                    json={"applied_version": version},
                ),
                "SyncResponse",
            )

        assert replica("singapore", remote, None) == fixture("sync_empty")
        initial = sync(None)
        second = replica("rome-2", backup, None)
        assert initial["artworks"] == second["artworks"]
        assert len(initial["artworks"]) == len(ROME) - 1, (
            "Start a fresh local MOCK_RESULT=discovery instance"
        )
        v = initial["catalog_version"]
        assert sync(v)["unchanged"]
        assert body(c.get("nodes"), "NodeList")["nodes"][0]["last_seen"]
        meta = fixture("recognize_metadata_on_site")
        rid = meta["request_id"] = str(uuid4())
        trevi = json.loads((ROOT / "Q185382.json").read_text())
        meta["candidate_ids"] = []
        meta["location"] = trevi["location"]
        image = (ROOT / (trevi["references"][0]["image_id"] + ".jpg")).read_bytes()
        files = {
            "image": ("demo.jpg", image, "image/jpeg"),
            "metadata": (None, json.dumps(meta), "application/json"),
        }
        start = perf_counter()
        result = body(c.post("recognize", files=files), "RecognitionResult")
        summary.update(
            request_id=rid,
            synthetic_roundtrip_ms=round((perf_counter() - start) * 1000, 2),
        )
        assert (
            result["reason"] == "synthetic_discovery"
            and result["artwork"]["name"] == trevi["name"]
        )
        assert body(c.post("recognize", files=files), "RecognitionResult") == result
        assert body(c.get("recognitions/" + rid), "RecognitionResult") == result
        updated = sync(v)
        assert updated["catalog_version"] > v and len(updated["artworks"]) == len(ROME)
        summary.update(
            initial_cards=len(initial["artworks"]),
            final_cards=len(updated["artworks"]),
            initial_version=v,
            final_version=updated["catalog_version"],
        )
        assert (
            replica("rome-2", backup, second["catalog_version"])["artworks"]
            == updated["artworks"]
        )
        assert replica("singapore", remote, 0)["unchanged"]
        summary["identical_replicas"] = True
        summary["empty_node_version"] = 0
        count = 0
        for item in updated["artworks"]:
            for ref in item["references"]:
                data = (
                    c.get(ref["asset_path"].removeprefix("/v1/"), headers=node)
                    .raise_for_status()
                    .content
                )
                assert hashlib.sha256(data).hexdigest() == ref["sha256"]
                count += 1
                summary["jpeg_bytes"] += len(data)
        assert count == sum(len(row["files"]) for row in ROME.values())
        sample = updated["artworks"][0]["references"][0]
        url = sample["asset_path"].removeprefix("/v1/")
        assert (
            hashlib.sha256(c.get(url, headers=backup).content).hexdigest()
            == sample["sha256"]
        )
        assert c.get(url, headers=remote).status_code == 403
        summary["verified_checksums"] = count
        history = dict(
            recognized_at=meta["captured_at"],
            resolved_by="cloud",
            mode=meta["mode"],
            status="recognized",
            artwork=result["artwork"],
        )
        assert c.put("history/" + rid, json=history).status_code == 204
        assert body(c.get("history"), "HistoryPage")["items"][0]["request_id"] == rid
        assert c.delete("history/" + rid).status_code == 204
        assert not body(c.get("history"), "HistoryPage")["items"]
        print(json.dumps(summary, indent=2))


if __name__ == "__main__":
    run()
