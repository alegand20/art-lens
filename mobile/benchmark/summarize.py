#!/usr/bin/env python3
"""Print the result tables of MethodBenchmarkTest. Usage: python3 benchmark/summarize.py

photos.csv gives the right artwork of each photo (empty: not in the catalogue) and its group:
`tuning` photos were used to choose the rules, `new` photos were not.
"""

import csv
import math
import statistics
import unicodedata
from pathlib import Path

FOLDER = Path(__file__).resolve().parent
METHODS = ["orb_500", "orb_1500", "sift_1500", "dinov2_small"]


def read(name: str) -> list[dict]:
    with open(FOLDER / name, encoding="utf-8", newline="") as file:
        return [{k: unicodedata.normalize("NFC", v) for k, v in row.items()} for row in csv.DictReader(file, delimiter=";")]


def p95(values: list[float]) -> float:
    """Nearest-rank percentile."""
    return sorted(values)[math.ceil(0.95 * len(values)) - 1]


def main() -> None:
    photos = {p["photo"]: p for p in read("photos.csv")}
    results = read("results.csv")
    assert {r["photo"] for r in results} == set(photos), "photos.csv and results.csv do not match"

    for group in ("new", "tuning"):
        print(f"\n{group} photos\nmethod | known: first, accepted right, accepted wrong, to edge | not in catalogue: accepted, rejected")
        for method in METHODS:
            rows = [(r, photos[r["photo"]]["artwork"]) for r in results
                    if r["method"] == method and photos[r["photo"]]["group"] == group]
            known = [(r["first"] == truth, r["accepted"] == "true") for r, truth in rows if truth]
            other = [r["accepted"] == "true" for r, truth in rows if not truth]
            print(f"{method} | {sum(f for f, _ in known)}/{len(known)}, {sum(f and a for f, a in known)}, "
                  f"{sum(a and not f for f, a in known)}, {sum(not a for _, a in known)} | {sum(other)}, {len(other) - sum(other)}")

    print("\ntimes in ms on all photos: median (p95)\nmethod | open | features | compare with 40 references | features + compare")
    for method in METHODS:
        rows = [r for r in results if r["method"] == method]
        columns = [[float(r[k]) for r in rows] for k in ("open_ms", "features_ms", "compare_ms")]
        columns.append([a + b for a, b in zip(columns[1], columns[2])])
        print(method, "|", " | ".join(f"{statistics.median(c):.0f} ({p95(c):.0f})" for c in columns))

    print("\ndinov2_small, photo by photo")
    for r in results:
        if r["method"] == "dinov2_small":
            truth, accepted = photos[r["photo"]]["artwork"], r["accepted"] == "true"
            verdict = ("right" if r["first"] == truth else "WRONG") if accepted else "edge" if truth else "rejected"
            print(f"{photos[r['photo']]['group']:6} {verdict:8} {r['photo']:32} {r['first']} {r['first_score']} / {r['second']} {r['second_score']}")


if __name__ == "__main__":
    main()
