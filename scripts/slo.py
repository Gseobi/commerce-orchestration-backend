"""Evaluate one saved Prometheus instant query of up[28d] without network access."""
import argparse
import json
import math
import sys

INTERVAL = 15
WINDOW = 28 * 86400
EXPECTED = WINDOW // INTERVAL
BUDGET = EXPECTED // 1000


def evaluate(response, instance, end):
    if response["status"] != "success" or response.get("warnings"):
        raise ValueError("incomplete query")
    data = response["data"]
    rows = data["result"]
    if data["resultType"] != "matrix" or not isinstance(rows, list) or len(rows) > 1:
        raise ValueError("expected one target")
    samples = []
    if rows:
        metric = rows[0]["metric"]
        if (metric["__name__"], metric["job"], metric["instance"]) != ("up", "commerce", instance):
            raise ValueError("unexpected target")
        samples = rows[0]["values"]
    if not isinstance(samples, list) or len(samples) > EXPECTED:
        raise ValueError("unexpected sample count")

    previous = end - WINDOW
    failures = consecutive = 0
    for index, (timestamp, value) in enumerate(samples):
        if not math.isfinite(timestamp) or not previous < timestamp <= end or value not in ("0", "1"):
            raise ValueError("invalid sample or window")
        if index and timestamp - previous < INTERVAL / 2:
            raise ValueError("unexpected scrape interval")
        if timestamp - previous > INTERVAL * 1.5:
            consecutive = 0
        if value == "0":
            failures += 1
            consecutive = 0
        else:
            consecutive += 1
        previous = timestamp
    missing = EXPECTED - len(samples)
    remaining = BUDGET - missing - failures
    healthy = consecutive >= 3 and end - previous <= INTERVAL
    return {"expected": EXPECTED, "missing": missing, "failures": failures,
            "remaining": remaining, "slo_met": remaining >= 0,
            "healthy_now": healthy, "gate": "pass" if healthy and remaining >= 0 else "hold"}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--instance", required=True)
    parser.add_argument("--end", type=int, required=True, help="query evaluation time in Unix seconds")
    args = parser.parse_args()
    try:
        report = evaluate(json.load(sys.stdin), args.instance, args.end)
    except (KeyError, TypeError, ValueError, OverflowError, AttributeError):
        parser.error("invalid Prometheus up[28d] response, target or time range")
    print(json.dumps(report))
    return int(report["gate"] != "pass")


if __name__ == "__main__":
    sys.exit(main())
