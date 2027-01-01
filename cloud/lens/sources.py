"""Public metadata only. Never fetch model-supplied URLs or transmit a user's JPEG to Wikimedia."""

import hashlib
import html
import re
from contextlib import contextmanager
from contextvars import ContextVar
from time import perf_counter
from io import BytesIO
from urllib.parse import quote, unquote, urlparse
from uuid import NAMESPACE_URL, uuid5

import requests
from PIL import Image, ImageOps

from . import location

HEADERS = {"User-Agent": "ArtLensSapienza/1.0 (https://github.com/alegand20/art-lens)"}
ERRORS = (
    requests.RequestException,
    KeyError,
    ValueError,
    TypeError,
    IndexError,
    OSError,
    Image.DecompressionBombError,
)
TYPES = ["monument", "statue", "fountain", "painting", "building", "other"]


_timings = ContextVar("source_timings", default=None)


@contextmanager
def measure_sources(fields):
    # FastAPI propagates the request context to its worker thread.
    fields.update(wikidata_ms=0.0, wikipedia_ms=0.0)
    token = _timings.set(fields)
    try:
        yield
    finally:
        _timings.reset(token)


@contextmanager
def _lookup(source):
    fields = _timings.get()
    if fields is None:
        yield
        return
    start = perf_counter()
    try:
        yield
    finally:
        ms = round((perf_counter() - start) * 1000, 3)
        key = source + "_ms"
        fields[key] = round(fields[key] + ms, 3)
        fields.setdefault(source + "_calls_ms", []).append(ms)


def query(domain, **params):
    if domain.endswith(".wikipedia"):
        with _lookup("wikipedia"):
            return _query(domain, **params)
    return _query(domain, **params)


def _query(domain, **params):
    r = requests.get(
        f"https://{domain}.org/w/api.php",
        params=dict(action="query", format="json", formatversion=2, **params),
        headers=HEADERS,
        timeout=4,
    )
    r.raise_for_status()
    return r.json()["query"]["pages"]


def nearby(location):
    if not location:
        return []
    # Only a coarse grid cell leaves our service.
    try:
        pages = query(
            "it.wikipedia",
            generator="geosearch",
            ggscoord=f"{location['lat']:.2f}|{location['lon']:.2f}",
            ggsradius=1500,
            ggslimit=15,
            prop="pageprops|coordinates",
            ppprop="wikibase_item",
        )
        return [
            dict(
                artwork_id="wd:" + p["pageprops"]["wikibase_item"],
                name=p["title"],
                location={k: p["coordinates"][0][k] for k in ("lat", "lon")},
            )
            for p in pages
            if p.get("pageprops", {}).get("wikibase_item") and p.get("coordinates")
        ]
    except ERRORS:
        return []


def _article_ids(titles):
    pages = query(
        "it.wikipedia",
        titles="|".join(titles),
        redirects=1,
        prop="pageprops",
        ppprop="wikibase_item|disambiguation",
    )
    ids = set()
    for page in pages:
        props = page.get("pageprops", {})
        qid = props.get("wikibase_item", "")
        if (
            page.get("ns") == 0
            and not page.get("missing")
            and "disambiguation" not in props
            and re.fullmatch(r"Q[1-9][0-9]{0,15}", qid)
        ):
            ids.add(qid)
    return ids


def identity(name):
    if not name or len(name) > 150 or "|" in name:
        return None
    ids = _article_ids([name])
    return ids.pop() if len(ids) == 1 else None


def resolve_artwork(name, author):
    """Use a creator qualifier only when the proposed title has no unique article."""
    qid = identity(name)
    if qid or not author or len(author) > 100 or "|" in author or "|" in name:
        return qid
    base = re.sub(r"\s*\([^()]+\)$", "", name).strip()
    if not base or not author.strip():
        return None
    qualifiers = dict.fromkeys((author.strip(), author.split()[-1]))
    titles = [f"{base} ({part})" for part in qualifiers]
    ids = _article_ids(titles)
    return ids.pop() if len(ids) == 1 else None


@_lookup("wikidata")
def entity(qid, *, timeout=5):
    if not re.fullmatch("Q[1-9][0-9]{0,15}", qid):
        raise ValueError("Invalid id")
    r = requests.get(
        f"https://www.wikidata.org/wiki/Special:EntityData/{qid}.json",
        headers=HEADERS,
        timeout=timeout,
    )
    r.raise_for_status()
    return r.json()["entities"][qid]


def values(data, prop):
    return [
        c["mainsnak"]["datavalue"]["value"]
        for c in data["claims"].get(prop, [])
        if c["rank"] != "deprecated" and "datavalue" in c["mainsnak"]
    ]


def _direct_location(data):
    try:
        return location.direct(data)
    except (*ERRORS, AttributeError, OverflowError):
        return None, False


def precise_location(data):
    # Automatic population keeps its stricter requirement of stated precision.
    point, estimated = _direct_location(data)
    return point is not None and not estimated


def locate_verified(item, data=None):
    """Optional enrichment only after visual confirmation. Never send GPS or images."""
    if item["location"] is not None or not item["artwork_id"].startswith("wd:"):
        return item
    try:
        qid = item["artwork_id"][3:]
        if data is None:
            data = entity(qid, timeout=3)
        if data["id"] != qid:
            return item
        point, estimated = location.direct(data)
        if point:
            if not estimated:
                return dict(item, location=point)
            source = dict(
                url=f"https://www.wikidata.org/wiki/{qid}#P625",
                title="Approximate coordinates · Wikidata",
            )
        else:
            result = location.venue(data, lambda key: entity(key, timeout=3))
            if not result:
                return item
            point, source = result
        return dict(item, location=point, sources=[*item["sources"], source])
    except (*ERRORS, AttributeError, OverflowError):
        return item


def card(data, kind, *, description=None):
    qid = data["id"]
    name = data["labels"]["it"]["value"]
    desc = description or data["descriptions"]["en"]["value"].strip()
    point, estimated = _direct_location(data)
    if not desc or not values(data, "P31") or not data["sitelinks"].get("itwiki"):
        raise ValueError("Insufficient evidence")
    return dict(
        artwork_id="wd:" + qid,
        name=name,
        description=desc,
        type=kind,
        location=None if estimated else point,
        verification_status="verified",
        sources=[
            dict(
                url="https://www.wikidata.org/wiki/" + qid, title="Wikidata · " + name
            ),
            dict(
                url="https://it.wikipedia.org/wiki/"
                + quote(data["sitelinks"]["itwiki"]["title"].replace(" ", "_")),
                title="Wikipedia · " + name,
            ),
        ],
        node_id=None,
        revision=1,
        references=[],
        image=None,
    )


def pending(name, kind):
    return dict(
        artwork_id="art:" + str(uuid5(NAMESPACE_URL, name.strip().casefold())),
        name=name,
        description=None,
        type=kind,
        location=None,
        verification_status="pending",
        sources=[],
        node_id=None,
        revision=1,
        references=[],
        image=None,
    )


def filename(ref):
    return unquote(ref["source_url"].split("/wiki/File:")[-1]).replace("_", " ")


def image_names(data):
    return list(
        dict.fromkeys(
            n.replace("_", " ")
            for n in values(data, "P18")
            if n.lower().endswith((".jpg", ".jpeg"))
        )
    )[:4]


def jpeg(raw, side):
    with Image.open(BytesIO(raw), formats=["JPEG"]) as im:
        if im.width * im.height > 32_000_000:
            raise ValueError("Too many pixels")
        im.draft("RGB", (side, side))
        im.thumbnail((side, side))
        out = BytesIO()
        ImageOps.exif_transpose(im).convert("RGB").save(out, "JPEG", quality=90)
        return out.getvalue()


def download(url):
    parsed = urlparse(url)
    if (
        parsed.scheme != "https"
        or parsed.netloc not in {"upload.wikimedia.org", "thumb.wikimedia.org"}
        or not parsed.path.startswith("/wikipedia/commons/")
    ):
        raise ValueError("Unexpected origin")
    with requests.get(
        url, stream=True, headers=HEADERS, allow_redirects=False, timeout=5
    ) as r:
        if r.status_code != 200:
            raise ValueError(f"Image HTTP {r.status_code}")
        data = bytearray()
        for block in r.iter_content(65536):
            data.extend(block)
            if len(data) > 8_000_000:
                raise ValueError("Image too large")
        return jpeg(data, 1280)


def references(data, multi=False, names=None):
    names = image_names(data) if names is None else names
    if not names:
        return
    pages = query(
        "commons.wikimedia",
        titles="|".join("File:" + n for n in names),
        prop="imageinfo",
        iiprop="url|extmetadata|mime",
        iiurlwidth=1280,
        iiextmetadatafilter="Artist|LicenseShortName|LicenseUrl",
    )
    for p in pages:
        try:
            info = p["imageinfo"][0]
            m = info["extmetadata"]
            license = m["LicenseShortName"]["value"]
            if (
                not re.fullmatch(
                    r"(?:CC BY(?:-SA)? [1-4]\.0|CC0|Public domain)", license
                )
                or info["mime"] != "image/jpeg"
            ):
                continue
            author = " ".join(
                html.unescape(re.sub("<[^>]+>", "", m["Artist"]["value"])).split()
            )
            if not author or len(author) > 400:
                continue
            url = info.get("thumburl", info["url"])
            raw = download(url)
            digest = hashlib.sha256(raw).hexdigest()
            meta = dict(
                source_url=info["descriptionurl"],
                author=author,
                license=license,
                license_url=m.get("LicenseUrl", {}).get("value"),
            )
            yield (
                dict(
                    image_id=digest,
                    sha256=digest,
                    asset_path="/v1/assets/" + digest,
                    revision=1,
                    **meta,
                ),
                dict(url=url, **meta),
                raw,
            )
        except ERRORS as error:
            if multi:
                print(p.get("title"), type(error).__name__, str(error)[:80])
