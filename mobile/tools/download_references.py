#!/usr/bin/env python3
"""Download the reference photos of the tests and of the mock edge from Wikimedia Commons.

The list is tools/references.json, copied from cloud/lens/rome.json. Photos and manifest go into
app/src/androidTest/assets/reference_photos, which is not in Git. Author and license come from Commons.
Files already downloaded are skipped.
"""

import hashlib
import html
import json
import re
import time
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parent
OUTPUT = ROOT.parent / "app/src/androidTest/assets/reference_photos"
API = "https://commons.wikimedia.org/w/api.php"
HEADERS = {"User-Agent": "reference-photo-downloader/1.0"}
WIDTH_PX = 1280


def fetch(url: str) -> bytes:
    for attempt in range(4):
        try:
            with urllib.request.urlopen(urllib.request.Request(url, headers=HEADERS), timeout=60) as response:
                return response.read()
        except urllib.error.HTTPError as error:
            if error.code not in (429, 503) or attempt == 3:
                raise
            time.sleep(10 * (attempt + 1))
    raise AssertionError("unreachable")


def file_info(title: str) -> dict:
    query = urllib.parse.urlencode({
        "action": "query", "format": "json", "formatversion": 2, "titles": f"File:{title}",
        "prop": "imageinfo", "iiprop": "url|extmetadata", "iiurlwidth": WIDTH_PX,
        "iiextmetadatafilter": "Artist|LicenseShortName",
    })
    page = json.loads(fetch(f"{API}?{query}"))["query"]["pages"][0]
    if "imageinfo" not in page:
        raise RuntimeError(f"Not found on Commons: {title}")
    return page["imageinfo"][0]


def plain_text(info: dict, key: str) -> str:
    value = info["extmetadata"].get(key, {}).get("value", "")
    text = " ".join(html.unescape(re.sub(r"<[^>]+>", " ", value)).split())
    if not text:
        raise RuntimeError(f"Missing {key} for {info['descriptionurl']}")
    return text


def main() -> None:
    OUTPUT.mkdir(parents=True, exist_ok=True)
    artworks = []
    for wikidata_id, artwork in json.loads((ROOT / "references.json").read_text("utf-8")).items():
        references = []
        for title in artwork["files"]:
            info = file_info(title)
            name = f"{wikidata_id}-{hashlib.sha256(title.encode()).hexdigest()[:8]}.jpg"
            target = OUTPUT / name
            if not target.exists():
                target.write_bytes(fetch(info.get("thumburl") or info["url"]))
                time.sleep(1)
            references.append({
                "file": name,
                "source_url": info["descriptionurl"],
                "author": plain_text(info, "Artist"),
                "license": plain_text(info, "LicenseShortName"),
            })
        artworks.append({"artwork_id": f"wd:{wikidata_id}", "name": artwork["name"], "references": references})
        print(f"{artwork['name']}: {len(references)} photos")
    (OUTPUT / "manifest.json").write_text(json.dumps({"artworks": artworks}, ensure_ascii=False, indent=2), "utf-8")


if __name__ == "__main__":
    main()
