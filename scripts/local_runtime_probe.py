"""Bounded local health probe. No credentials, order writes or external hosts."""
import argparse
import concurrent.futures
import http.client
import json
import math
import os
import shutil
import statistics
import subprocess
import time


def request(port):
    connection = http.client.HTTPConnection("127.0.0.1", port, timeout=3)
    start = time.monotonic()
    try:
        connection.request("GET", "/actuator/health")
        response = connection.getresponse()
        response.read(8192)
        status = response.status
    except (OSError, http.client.HTTPException):
        status = 0
    finally:
        connection.close()
    return status, (time.monotonic() - start) * 1000


def summarize(samples):
    times = sorted(elapsed for _, elapsed in samples)
    return {"samples": len(times), "failed": sum(status != 200 for status, _ in samples),
            "median_ms": round(statistics.median(times), 2),
            "p95_ms": round(times[math.ceil(.95 * len(times)) - 1], 2),
            "p99_ms": round(times[math.ceil(.99 * len(times)) - 1], 2)}


def snapshot(pid):
    # Print aggregate heap information only. Do not dump JVM arguments or environment.
    if pid and shutil.which("jcmd"):
        subprocess.run(["jcmd", str(pid), "GC.heap_info"], timeout=15, check=True)
    if shutil.which("docker"):
        env = {key: value for key, value in os.environ.items()
               if key not in ("DOCKER_HOST", "DOCKER_CONTEXT")}
        subprocess.run(["docker", "--context", "default", "stats", "--no-stream",
                        "--format", "{{.Name}} {{.CPUPerc}} {{.MemUsage}} {{.BlockIO}} {{.NetIO}}",
                        "commerce-orchestration-postgres", "commerce-orchestration-kafka"],
                       env=env, timeout=20, check=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--port", type=int, default=8080)
    parser.add_argument("--pid", type=int)
    parser.add_argument("--workers", type=int, default=2)
    parser.add_argument("--count", type=int, default=20)
    args = parser.parse_args()
    if not (1 <= args.port <= 65535 and 1 <= args.workers <= 8 and 1 <= args.count <= 200):
        parser.error("port 1..65535, workers 1..8, count 1..200")
    if args.pid is not None and args.pid < 1:
        parser.error("positive application PID required")
    snapshot(args.pid)
    with concurrent.futures.ThreadPoolExecutor(max_workers=args.workers) as pool:
        result = summarize(list(pool.map(request, [args.port] * args.count)))
    print(json.dumps(result), flush=True)
    snapshot(args.pid)
    return int(result["failed"] > 0)


if __name__ == "__main__":
    raise SystemExit(main())
