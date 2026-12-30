"""One bounded pass over underfilled nodes. Runs independently from HTTP requests."""

import argparse
import json
import os
import re
import time
from pathlib import Path

import requests

from . import itineraries, jobs, sources
from .core import Problem, catalog, covers, duplicate, publish, snapshot, validate

MANIFEST = json.loads(Path(__file__).with_name("itineraries.json").read_text())
REVIEWED = MANIFEST["works"]

# Conservative selection for the demo. Avoid populating replicas with cities,
# transport stops or people returned by the geographic search.
KINDS = {
    "fountain": r"fontana|fontanile",
    "statue": r"statua|scultura|busto|gruppo scultoreo",
    "painting": r"dipinto|affresco|quadro",
    "monument": r"monumento|arco di trionfo|arco trionfale|obelisco|colonna onoraria|mausoleo|anfiteatro|acquedotto|complesso archeologico|ponte|tempio",
    "building": r"edificio|grattacielo|palazzo|chiesa|basilica|cattedrale|castello|teatro|torre|sinagoga|moschea|cappella|villa|abbazia|convento",
}


def classify(description):
    return next(
        (
            kind
            for kind, pattern in KINDS.items()
            if re.match(
                r"^(?:(?:antico|antica|grande|ex|storico|storica) )?(?:"
                + pattern
                + r")\b",
                description.lower(),
            )
        ),
        None,
    )


def languages(links):
    return sum(
        k.endswith("wiki")
        and k
        not in {
            "commonswiki",
            "specieswiki",
            "metawiki",
            "wikidatawiki",
            "mediawikiwiki",
        }
        for k in links
    )


def ranked(node, known):
    point = node["center"]
    # Wikimedia GeoSearch accepts radii up to 10 km. Filter again using the
    # actual Wikidata position before storing anything.
    for limit in (250, 100):
        try:
            pages = sources.query(
                "it.wikipedia",
                generator="geosearch",
                ggscoord=f"{point['lat']:.3f}|{point['lon']:.3f}",
                ggsradius=max(10, min(10000, int(node["radius_m"]))),
                ggslimit=limit,
                prop="pageprops|coordinates",
                ppprop="wikibase_item",
            )
            break
        except sources.ERRORS:
            if limit == 100:
                raise
            time.sleep(2)
    ids = sorted(
        {
            p["pageprops"]["wikibase_item"]
            for p in pages
            if p.get("pageprops", {}).get("wikibase_item")
        }
        - known
    )
    candidates = []
    for start in range(0, len(ids), 50):
        r = requests.get(
            "https://www.wikidata.org/w/api.php",
            headers=sources.HEADERS,
            timeout=12,
            params=dict(
                action="wbgetentities",
                format="json",
                ids="|".join(ids[start : start + 50]),
                languages="it",
                props="descriptions|sitelinks",
            ),
        )
        r.raise_for_status()
        for qid, info in r.json()["entities"].items():
            kind = classify(info.get("descriptions", {}).get("it", {}).get("value", ""))
            if kind:
                candidates.append((languages(info["sitelinks"]), qid, kind))
        time.sleep(0.25)
    return sorted(candidates, key=lambda x: (-x[0], x[1]))


def pictures(data):
    names = sources.image_names(data)
    for lang in ("it", "en", "fr", "de", "es", "nl", "pt", "ja", "pl"):
        if len(names) >= 6:
            break
        title = data["sitelinks"].get(lang + "wiki", {}).get("title")
        if not title:
            continue
        try:
            page = sources.query(
                lang + ".wikipedia",
                titles=title,
                prop="pageimages|pageprops",
                piprop="name",
                ppprop="wikibase_item",
            )[0]
            filename = page["pageimage"].replace("_", " ")
            if (
                page["pageprops"]["wikibase_item"] == data["id"]
                and filename.lower().endswith((".jpg", ".jpeg"))
                and filename not in names
            ):
                names.append(filename)
        except sources.ERRORS:
            continue
    return names


def extra_views(data, existing, used, *, reviewed=None):
    """Consider multiple editions of the same Wikidata item. Never reuse the query photo."""
    originals = {sources.filename(r).casefold() for r in existing}
    names = [
        name
        for name in (reviewed or pictures(data))
        if name.casefold() not in originals
    ]
    if not names:
        return
    views = sources.references(data, names=names)
    if reviewed:
        available = {sources.filename(v[0]): v for v in views}
        views = (available[name] for name in names if name in available)
    for ref, web, raw in views:
        original = sources.filename(ref).casefold()
        if ref["sha256"] in used or original in originals:
            continue
        try:
            validate("CloudReference", ref)
        except Problem:
            continue
        used.add(ref["sha256"])
        originals.add(original)
        yield ref, web, raw


def make_card(node, qid, kind):
    data = sources.entity(qid)
    if not sources.precise_location(data):
        return
    item = sources.card(data, kind)
    if data["id"] != qid or not covers(node, item["location"]):
        return
    assets = {}
    for ref, web, raw in extra_views(data, [], set()):
        assets[ref["image_id"]] = raw
        item["references"].append(ref)
        item["image"] = item["image"] or web
        if len(assets) == 3:
            return validate("Artwork", item), assets
    # Prefer the next ranked candidate if we cannot document three distinct views.


def top_up(store, item, cat):
    if item["verification_status"] != "verified" or len(item["references"]) >= 3:
        return False
    reviewed = REVIEWED.get(item["artwork_id"], {}).get("files")
    data = {}
    if not reviewed:
        data = sources.entity(item["artwork_id"][3:])
        if "wd:" + data["id"] != item["artwork_id"]:
            return False
    used = {r["sha256"] for a in cat["items"].values() for r in a["references"]}
    refs = list(item["references"])
    image = item["image"]
    for ref, web, raw in extra_views(data, refs, used, reviewed=reviewed):
        if not image and web:
            image = validate("WebImage", web)
        store.upload(ref["image_id"], raw)
        refs.append(ref)
        if len(refs) >= 3:
            break
    if refs == item["references"]:
        return False
    result = publish(store, [dict(item, references=refs, image=image)], enrich=True)
    return result["items"][item["artwork_id"]]["references"] == refs


def populate(store, minimum, *, export=None, attempts=40):
    """Derive work from the registry on each run. Each publication is visible on the next pull."""
    if minimum < 0:
        raise ValueError("Invalid minimum")
    report = {}
    checked = set()
    searched = set()
    ids = itineraries.installed(store)
    for node in catalog(store)["nodes"]:
        if not node["enabled"]:
            continue
        key = node["node_id"]
        cat = catalog(store)
        initial = len(snapshot(cat, key))
        enriched = []
        for item in jobs.candidates(cat, node, ids):
            artwork_id = item["artwork_id"]
            if artwork_id in checked:
                continue
            if len(checked) >= attempts:
                break
            checked.add(artwork_id)
            try:
                if top_up(store, item, cat):
                    enriched.append(artwork_id)
                    cat = catalog(store)
            except sources.ERRORS:
                continue
        if initial >= minimum and not enriched:
            continue
        report[key] = {
            "before": initial,
            "minimum": minimum,
            "added": [],
            "enriched": enriched,
        }
        area = (node["center"]["lat"], node["center"]["lon"], node["radius_m"])
        if initial >= minimum or area in searched:
            continue
        searched.add(area)
        known = {k[3:] for k in cat["items"] if k.startswith("wd:")}
        try:
            choices = ranked(node, known)
        except sources.ERRORS as e:
            report[key]["error"] = type(e).__name__
            continue
        for score, qid, kind in choices[:attempts]:
            cat = catalog(store)
            if len(snapshot(cat, key)) >= minimum or node not in cat["nodes"]:
                break
            if "wd:" + qid in cat["items"]:
                continue
            try:
                result = make_card(node, qid, kind)
            except (*sources.ERRORS, Problem):
                continue
            if not result:
                continue
            item, assets = result
            if duplicate(item, cat["items"].values()):
                continue
            for img, raw in assets.items():
                store.upload(img, raw)
            if "wd:" + qid not in publish(store, [item])["items"]:
                continue
            if export:
                export.mkdir(parents=True, exist_ok=True)
                for img, raw in assets.items():
                    (export / (img + ".jpg")).write_bytes(raw)
                (export / (qid + ".json")).write_text(
                    json.dumps(item, indent=2, ensure_ascii=False)
                )
            checked.add(item["artwork_id"])
            report[key]["added"].append(qid)
            print(
                json.dumps(
                    dict(
                        event="catalog_add",
                        node=key,
                        qid=qid,
                        name=item["name"],
                        languages=score,
                    ),
                    ensure_ascii=False,
                ),
                flush=True,
            )
    for key, row in report.items():
        row["after"] = len(snapshot(catalog(store), key))
        row["missing"] = max(0, minimum - row["after"])
    return report


def main():
    parser = argparse.ArgumentParser()
    target = parser.add_mutually_exclusive_group(required=True)
    target.add_argument("--local-db", type=Path)
    target.add_argument("--cloud", action="store_true")
    parser.add_argument("--export", type=Path)
    args = parser.parse_args()
    if args.cloud:
        from .runtime import backend

        store = backend()
    else:
        from .demo import LocalCatalog

        if not args.local_db.is_file():
            parser.error("Register a local node first")
        store = LocalCatalog(args.local_db)
    minimum = int(os.getenv("MIN_ARTWORKS", "20"))
    if args.cloud:
        result = jobs.run_job(store, minimum, populate, export=args.export)
    else:
        result = populate(store, minimum, export=args.export)
    print(json.dumps(result, indent=2))
    if any("error" in row for row in result.values()):
        raise SystemExit(1)


if __name__ == "__main__":
    main()
