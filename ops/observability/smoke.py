"""Linux Docker smoke test with synthetic data and disposable containers."""
import argparse
import base64
import json
import math
import secrets
import subprocess
import time
from contextlib import ExitStack
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path
from threading import Thread
from urllib.error import URLError
from urllib.parse import urlencode
from urllib.request import Request, urlopen

ROOT = Path(__file__).resolve().parent
PROM = "prom/prometheus:v3.5.0"
GRAFANA = "grafana/grafana:12.1.1"
MOUNT = f"{ROOT}:/checks:ro"
BASE = "http://127.0.0.1:13000/api"
PASSWORD = secrets.token_hex(20)
AUTH = base64.b64encode(f"admin:{PASSWORD}".encode()).decode()


class Fixture(BaseHTTPRequestHandler):
    def do_GET(self):
        count = int(time.monotonic())
        body = f"""commerce_jvm_heap_used_bytes 40
commerce_jvm_heap_max_bytes 100
commerce_jvm_gc_seconds_total {count}
commerce_scheduler_busy_seconds_total{{pool="relay"}} {count}
commerce_db_active{{pool="primary"}} 1
commerce_db_max{{pool="primary"}} 2
commerce_db_pending{{pool="primary"}} 0
commerce_kafka_publish_total{{outcome="success"}} {count * 9}
commerce_kafka_publish_total{{outcome="failure"}} {count}
""".encode()
        self.send_response(200)
        self.send_header("Content-Type", "text/plain; version=0.0.4")
        self.end_headers()
        self.wfile.write(body)


def api(path, payload=None):
    req = Request(BASE + path, json.dumps(payload).encode() if payload else None,
                  {"Authorization": "Basic " + AUTH, "Content-Type": "application/json"})
    with urlopen(req, timeout=5) as response:
        return json.load(response)


def launch(stack, image, env, *args):
    name = "commerce-check-" + secrets.token_hex(6)
    command = ["docker", "run", "-d", "--rm", "--network=host", "--name", name]
    for key, value in env.items():
        command.extend(["-e", f"{key}={value}"])
    stack.callback(subprocess.run, ["docker", "rm", "-f", name])
    if subprocess.call(command + ["-v", MOUNT, image, *args]) != 0:
        raise RuntimeError(f"Cannot start {image}")


def verify():
    for _ in range(60):
        try:
            if api("/health")["database"] == "ok":
                break
        except URLError:
            pass
        time.sleep(1)
    else:
        raise RuntimeError("Grafana readiness timeout")
    api("/datasources", {"name": "commerce", "uid": "commerce", "type": "prometheus",
                         "access": "proxy", "url": "http://127.0.0.1:19090"})
    dashboard = json.loads((ROOT / "grafana.json").read_text())
    api("/dashboards/db", {"dashboard": dashboard})
    panels = api("/dashboards/uid/commerce-runtime")["dashboard"]["panels"]
    if len(panels) != 8:
        raise RuntimeError("Dashboard import incomplete")
    for panel in panels:
        if panel["datasource"]["uid"] != "${prometheus}" or not panel["targets"]:
            raise RuntimeError(panel["title"])
        for target in panel["targets"]:
            path = "/datasources/proxy/uid/commerce/api/v1/query?" + urlencode({"query": target["expr"]})
            for _ in range(45):
                try:
                    rows = api(path)["data"]["result"]
                    if rows and all(math.isfinite(float(r["value"][1])) for r in rows):
                        if target["expr"].startswith("up{") and float(rows[0]["value"][1]) != 1:
                            raise RuntimeError("Scrape failed")
                        break
                except URLError as exc:
                    if getattr(exc, "code", None) not in (502, 503):
                        raise
                time.sleep(1)
            else:
                raise RuntimeError(target["expr"])
        print("Panel OK", panel["title"], flush=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--rules-only", action="store_true",
                        help="Validate config and replay alerts without launching the live stack")
    options = parser.parse_args()
    for args in (["check", "config", "prometheus.yml"], ["test", "rules", "rules-test.yml"]):
        print("promtool", *args, flush=True)
        result = subprocess.run(["docker", "run", "--rm", "-v", MOUNT, "-w", "/checks",
                                 "--entrypoint=/bin/promtool", PROM, *args])
        if result.returncode:
            print("::error::promtool failed. Reproduce with python3 ops/observability/smoke.py --rules-only",
                  flush=True)
            raise SystemExit(result.returncode)
    if options.rules_only:
        raise SystemExit(0)
    print("Starting live Prometheus and Grafana checks", flush=True)
    with ExitStack() as stack:
        server = stack.enter_context(HTTPServer(("127.0.0.1", 9464), Fixture))
        Thread(target=server.serve_forever, daemon=True).start()
        stack.callback(server.shutdown)
        launch(stack, PROM, {}, "--config.file=/checks/prometheus.yml",
               "--web.listen-address=127.0.0.1:19090", "--storage.tsdb.path=/prometheus")
        launch(stack, GRAFANA, {"GF_SERVER_HTTP_ADDR": "127.0.0.1", "GF_SERVER_HTTP_PORT": "13000",
                                "GF_SECURITY_ADMIN_PASSWORD": PASSWORD, "GF_ANALYTICS_REPORTING_ENABLED": "false",
                                "GF_PLUGINS_PREINSTALL_DISABLED": "true"})
        verify()
