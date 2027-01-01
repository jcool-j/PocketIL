"""Summarize the synthetic Android UI run. No personal content in output."""
import csv
import statistics
import sys
from collections import defaultdict

# Proposed p90 targets for a physical entry-level handset. A short, shared CI
# emulator run is useful for comparisons but cannot certify these targets.
BUDGET_MS = dict(cold_launch=3000, activity_style=3000, district=1500,
                 district_markers=2000, suggestions=700, ime_results=850)


def summary(path):
    samples = defaultdict(list)
    with open(path, newline="", encoding="utf8") as f:
        for row in csv.DictReader(f, delimiter="\t"):
            profile, operation = row["profile"], row["operation"]
            elapsed = int(row["ms"])
            if (profile not in {"default", "compact"} or operation not in BUDGET_MS
                    or not 0 <= elapsed <= 120000):
                raise ValueError("Unexpected timing data")
            samples[profile, operation].append(elapsed)
    for operation in BUDGET_MS:
        if len(samples["default", operation]) < (3 if operation == "cold_launch" else 1):
            raise ValueError(f"Missing default {operation} timings")
    for operation in ("activity_style", "district", "district_markers"):
        if not samples["compact", operation]:
            raise ValueError(f"Missing compact {operation} timings")
    return {key: statistics.median(values) for key, values in samples.items()}


def main(current, baseline=None):
    reference = summary(baseline) if baseline else {}
    for key, ms in sorted(summary(current).items()):
        profile, operation = key
        change = ""
        if key in reference:
            old = reference[key]
            change = f" delta={ms-old:+g}ms"
            if ms > old * 1.25 and ms - old >= 200:
                change += " investigate"
        target = BUDGET_MS[operation]
        print(f"PERF {profile} {operation} median={ms:g}ms target={target}ms{change}")


if __name__ == "__main__":
    main(*sys.argv[1:])
