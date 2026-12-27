"""Aggregate measurements provided by the three developers. No network or inference."""

import csv
import json
import math
import statistics
import sys
from collections import Counter, defaultdict


def summarize(rows):
    groups = defaultdict(list)
    for row in rows:
        groups[row["configuration"]].append(row)
    result = {}
    samples = None
    for name, g in groups.items():
        current = {(r["sample"], r["truth"]) for r in g}
        if len(current) != len(g) or (samples is not None and current != samples):
            raise ValueError(
                "Use identical samples and labels, one row per sample per configuration"
            )
        samples = current
        ms = sorted(float(r["total_ms"]) for r in g)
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
    with open(sys.argv[1], newline="") as f:
        print(json.dumps(summarize(csv.DictReader(f)), indent=2))
