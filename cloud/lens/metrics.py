"""Aggregate measurements provided by the three developers. No network or inference."""

import argparse
import csv
import json
import math
import statistics
from collections import Counter, defaultdict

CONFIGURATIONS = {"cloud-only", "gps-compass-sift-cloud", "dinov2-megaloc-cloud"}


def summarize(rows, *, compare=False):
    groups = defaultdict(list)
    for row in rows:
        if row.get("origin") == "itinerary":
            continue
        if row["status"] not in {"recognized", "unknown", "uncertain"}:
            raise ValueError("Only completed recognition results are comparable")
        groups[row["configuration"]].append(row)
    if compare and set(groups) != CONFIGURATIONS:
        raise ValueError(
            "Expected configurations: " + ", ".join(sorted(CONFIGURATIONS))
        )
    result = {}
    samples = None
    for name, g in groups.items():
        current = {(r["sample"], r["truth"]) for r in g}
        if (
            len({r["sample"] for r in g}) != len(g)
            or any(not r["sample"] for r in g)
            or (samples is not None and current != samples)
        ):
            raise ValueError(
                "Use identical samples and labels, one row per sample per configuration"
            )
        samples = current
        ms = sorted(float(r["total_ms"]) for r in g)
        if any(not math.isfinite(t) or t < 0 for t in ms):
            raise ValueError("Invalid elapsed time")
        yes = [r for r in g if r["status"] == "recognized"]
        good = [r for r in yes if r["truth"] and r["truth"] == r["prediction"]]
        negative = sum(
            1 for r in g if not r["truth"] and r["status"] in ("unknown", "uncertain")
        )
        result[name] = dict(
            samples=len(g),
            mean_ms=round(statistics.mean(ms), 2),
            p95_ms=ms[math.ceil(0.95 * len(ms)) - 1],
            accuracy=(len(good) + negative) / len(g),
            false_matches=len(yes) - len(good),
            rejection_rate=1 - len(yes) / len(g),
            correct_by_tier=Counter(r["tier"] for r in good),
            **{
                k: sum(int(r[k]) for r in g)
                for k in (
                    "mobile_edge_bytes",
                    "edge_cloud_bytes",
                    "direct_cloud_bytes",
                    "sync_bytes",
                    "gemini_calls",
                )
            },
        )
    return result


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("file")
    parser.add_argument(
        "--compare", action="store_true", help="Require all three exam configurations"
    )
    args = parser.parse_args()
    with open(args.file, newline="") as f:
        print(json.dumps(summarize(csv.DictReader(f), compare=args.compare), indent=2))
