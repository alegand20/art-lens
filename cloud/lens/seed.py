"""Run locally to review the seed before uploading anything to Google Cloud."""

import json
import time
from pathlib import Path

from .sources import ERRORS, card, entity, references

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


def main():
    ROOT.mkdir(parents=True, exist_ok=True)
    for qid, row in ROME.items():
        name, kind = row["name"], row["type"]
        try:
            path = ROOT / f"{qid}.json"
            refs = json.loads(path.read_text())["references"] if path.exists() else []
            if len(refs) == 2 and all(
                (ROOT / (r["image_id"] + ".jpg")).exists() for r in refs
            ):
                continue
            data = entity(qid)
            item = card(data, kind)
            print(name, qid, item["description"], item["location"])
            for ref, web, raw in references(data, multi=True, names=row["files"]):
                if ref in item["references"]:
                    continue
                (ROOT / (ref["image_id"] + ".jpg")).write_bytes(raw)
                item["references"].append(ref)
                if not item["image"]:
                    item["image"] = web
                print("  ", web["source_url"], web["license"])
                if len(item["references"]) >= 2:
                    break
            path.write_text(json.dumps(item, indent=2, ensure_ascii=False))
        except ERRORS as error:
            print(name, str(error)[:140])
        time.sleep(1)
    for qid in ROME:
        path = ROOT / f"{qid}.json"
        if not path.exists() or len(json.loads(path.read_text())["references"]) != 2:
            raise SystemExit("Incomplete seed. Retry for " + qid)

    attributions()


if __name__ == "__main__":
    main()
