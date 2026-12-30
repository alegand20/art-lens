#!/usr/bin/env python3
"""Write tools/mock_catalog.json, the catalogue of the MOCK edge (tools/mock_edge.py).

The vectors are real: this script computes them from the reference photos with the model of the app. The
cards are only for tests: name and photos are real, the description says that it is a mock. Coordinates come from
Wikidata. The result is in Git, so this script is needed only when photos or model change.

Needs: pip install numpy opencv-python-headless==4.14.0.94 onnxruntime==1.32.0
Run first tools/download_references.py and tools/export_dinov2.py.
"""

import base64
import hashlib
import json
import math
import urllib.parse
import urllib.request
from pathlib import Path

import cv2
import numpy as np
import onnxruntime

ROOT = Path(__file__).resolve().parent
PHOTOS = ROOT.parent / "app/src/androidTest/assets/reference_photos"
MODEL = ROOT.parent / "app/src/main/assets/models/dinov2s_224_int8.onnx"
SIDE = 224
MEAN = np.array([0.485, 0.456, 0.406], np.float32)
STD = np.array([0.229, 0.224, 0.225], np.float32)


def preprocess(path: Path) -> np.ndarray:
    """Recipe `dinov2s-224-v1` of the API contract, all in float32 like the app."""
    image = cv2.cvtColor(cv2.imread(str(path)), cv2.COLOR_BGR2RGB)
    height, width = image.shape[:2]
    longest = max(height, width)
    # Multiply first and send halves up, like the app and the edge. Python's round() sends them to the even number.
    width, height = (max(1, math.floor(side * SIDE / longest + 0.5)) for side in (width, height))
    image = cv2.resize(image, (width, height), interpolation=cv2.INTER_AREA)
    top, left = (SIDE - height) // 2, (SIDE - width) // 2
    image = cv2.copyMakeBorder(
        image, top, SIDE - height - top, left, SIDE - width - left, cv2.BORDER_CONSTANT, value=(124, 116, 104)
    )
    return ((image.astype(np.float32) / np.float32(255) - MEAN) / STD).transpose(2, 0, 1)[None]


def coordinates(wikidata_ids: list[str]) -> dict[str, dict]:
    query = urllib.parse.urlencode(
        {"action": "wbgetentities", "format": "json", "props": "claims", "ids": "|".join(wikidata_ids)}
    )
    request = urllib.request.Request(
        f"https://www.wikidata.org/w/api.php?{query}", headers={"User-Agent": "mock-catalog-builder/1.0"}
    )
    with urllib.request.urlopen(request, timeout=60) as response:
        entities = json.load(response)["entities"]
    result = {}
    for wikidata_id in wikidata_ids:
        value = entities[wikidata_id]["claims"]["P625"][0]["mainsnak"]["datavalue"]["value"]
        result[wikidata_id] = {"lat": round(value["latitude"], 6), "lon": round(value["longitude"], 6)}
    return result


def web_image(reference: dict) -> dict:
    """The first reference photo, reduced by Wikimedia Commons, with its real author and license."""
    title = reference["source_url"].split("/wiki/File:", 1)[1]
    return {
        "url": f"https://commons.wikimedia.org/wiki/Special:FilePath/{title}?width=960",
        "source_url": reference["source_url"],
        "author": reference["author"],
        "license": reference["license"],
    }


def main() -> None:
    session = onnxruntime.InferenceSession(str(MODEL), providers=["CPUExecutionProvider"])
    types = {key: value["type"] for key, value in json.loads((ROOT / "references.json").read_text("utf-8")).items()}
    manifest = json.loads((PHOTOS / "manifest.json").read_text("utf-8"))["artworks"]
    positions = coordinates([artwork["artwork_id"].removeprefix("wd:") for artwork in manifest])

    artworks = []
    for artwork in manifest:
        wikidata_id = artwork["artwork_id"].removeprefix("wd:")
        references = []
        for reference in artwork["references"]:
            path = PHOTOS / reference["file"]
            vector = session.run(None, {"image": preprocess(path)})[0][0]
            references.append({
                "image_id": path.stem,
                "revision": 1,
                "sha256": hashlib.sha256(path.read_bytes()).hexdigest(),
                "source_url": reference["source_url"],
                "author": reference["author"],
                "license": reference["license"],
                "embedding_b64": base64.b64encode(vector.astype("<f4").tobytes()).decode(),
                "thumbnail_path": f"/v1/references/{path.stem}/thumbnail",
            })
        artworks.append({
            "artwork_id": artwork["artwork_id"],
            "name": artwork["name"],
            "description": "MOCK: scheda di prova, non è una descrizione verificata.",
            "type": types[wikidata_id],
            "location": positions[wikidata_id],
            "verification_status": "verified",
            "sources": [{"url": f"https://www.wikidata.org/wiki/{wikidata_id}", "title": "Wikidata"}],
            "image": web_image(references[0]),
            "node_id": "mock-rome",
            "revision": 1,
            "references": references,
        })
    text = json.dumps({"embedding_version": "dinov2s-224-v1", "artworks": artworks}, ensure_ascii=False, indent=1)
    (ROOT / "mock_catalog.json").write_text(text + "\n", "utf-8")
    print(f"{len(artworks)} artworks, {sum(len(a['references']) for a in artworks)} vectors")


if __name__ == "__main__":
    main()
