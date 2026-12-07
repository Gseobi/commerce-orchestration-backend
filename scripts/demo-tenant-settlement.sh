#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")/.."
docker info >/dev/null
./gradlew --no-daemon --no-parallel integrationTest --rerun-tasks \
    --tests '*TenantPaymentApprovalIntegrationTest' \
    --tests '*TenantSettlementLeaseIntegrationTest'

python3 - <<'PYTHON'
from pathlib import Path
from xml.etree import ElementTree

reports = Path("build/test-results/integrationTest")
for name in ("TenantPaymentApprovalIntegrationTest", "TenantSettlementLeaseIntegrationTest"):
    paths = list(reports.glob(f"TEST-*.{name}.xml"))
    if len(paths) != 1:
        raise SystemExit(f"Expected one JUnit report for {name}")
    suite = ElementTree.parse(paths[0]).getroot()
    if not int(suite.attrib["tests"]) or any(int(suite.attrib[key]) for key in ("failures", "errors", "skipped")):
        raise SystemExit(f"Unsuccessful or skipped scenarios in {name}")
    print(f"{name}: {suite.attrib['tests']} scenarios passed")
    for line in (suite.findtext("system-out") or "").splitlines():
        if line.startswith(("Approval replay:", "Recovered lease:")):
            print(line)
PYTHON
