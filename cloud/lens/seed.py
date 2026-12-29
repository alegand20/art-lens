"""Run locally to review the seed before uploading anything to Google Cloud."""

import hashlib
import json
import time
from pathlib import Path

from .core import check_references, validate
from .sources import ERRORS, card, entity, filename, references

ROME = json.loads(Path(__file__).with_name("rome.json").read_text())
ROOT = Path("local/roma")


def attributions():
    text = [
        "# Art Lens · riferimenti di Roma",
        "",
        "Foto da Wikimedia Commons, ridimensionate e ricodificate in JPEG senza EXIF. Le copie mantengono le licenze indicate per gli originali. Dati strutturati da Wikidata sotto CC0.",
        "",
    ]
    for path in sorted(ROOT.glob("Q*.json")):
        a = json.loads(path.read_text())
        text.extend([f"## [{a['name']}]({a['sources'][0]['url']})", ""])
        for ref in a["references"]:
            lic = ref["license"]
            if ref.get("license_url"):
                lic = f"[{lic}]({ref['license_url']})"
            text.append(
                f"- [{ref['image_id'][:10]}]({ref['image_id']}.jpg) · {ref['author']} · {lic} · [Originale]({ref['source_url']})"
            )
        text.append("")
    (ROOT / "ATTRIBUZIONI.md").write_text(chr(10).join(text))


def cached(ref):
    validate("CloudReference", ref)
    path = ROOT / (ref["sha256"] + ".jpg")
    return (
        ref["image_id"] == ref["sha256"]
        and ref["author"]
        and ref["license"]
        and path.exists()
        and hashlib.sha256(path.read_bytes()).hexdigest() == ref["sha256"]
    )


def prepare(qid, row):
    files = row["files"]
    if not 3 <= len(set(files)) == len(files) <= 4:
        raise ValueError("Expected three or four different files")
    path = ROOT / f"{qid}.json"
    item = (
        json.loads(path.read_text())
        if path.exists()
        else card(entity(qid), row["type"], description=row["description"])
    )
    if item["artwork_id"] != "wd:" + qid:
        raise ValueError("Unexpected identity")
    # Update old local catalogs without downloading reviewed images again.
    previous_name = item["name"]
    item["name"] = row["name"]
    for source in item["sources"]:
        prefix, separator, label = source["title"].partition(" · ")
        if separator and label == previous_name and prefix in {"Wikidata", "Wikipedia"}:
            source["title"] = prefix + separator + item["name"]
    item["description"] = row["description"]
    refs = {
        filename(r): r for r in item["references"] if filename(r) in files and cached(r)
    }
    missing = [name for name in files if name not in refs]
    if missing:
        for ref, web, raw in references({}, multi=True, names=missing):
            name = filename(ref)
            if name not in missing:
                continue
            (ROOT / (ref["image_id"] + ".jpg")).write_bytes(raw)
            refs[name] = ref
            if name == files[0]:
                item["image"] = web
        time.sleep(1)
    item["references"] = [refs[name] for name in files if name in refs]
    if len(refs) != len(files):
        raise ValueError("Missing Commons files: " + str(set(files) - refs.keys()))
    validate("Artwork", item)
    check_references([item])
    body = json.dumps(item, indent=2, ensure_ascii=False)
    if not path.exists() or path.read_text() != body:
        path.write_text(body)
    return item


def main():
    ROOT.mkdir(parents=True, exist_ok=True)
    items = []
    for qid, row in ROME.items():
        try:
            items.append(prepare(qid, row))
        except ERRORS as error:
            print(row["name"], str(error)[:140])
    if len(items) != len(ROME):
        raise SystemExit("Incomplete seed. Retry the missing works.")
    check_references(items)
    attributions()
    trevi = next(a for a in items if a["artwork_id"] == "wd:Q185382")
    jpeg = ROOT / (trevi["references"][0]["image_id"] + ".jpg")
    (ROOT.parent / "postman.jpg").write_bytes(jpeg.read_bytes())
    print(len(items), "works,", sum(len(a["references"]) for a in items), "references")


if __name__ == "__main__":
    main()
