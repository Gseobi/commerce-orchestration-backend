#!/usr/bin/env python3
"""Select Gradle suites for the tree GitHub actually checks out for a PR."""

import argparse
import json
import os
from pathlib import Path
import re
import subprocess
import xml.etree.ElementTree as ET

PACKAGE = "io.github.gseobi.commerce.orchestration"
JAVA = Path(PACKAGE.replace(".", "/"))
MAIN = Path("src/main/java") / JAVA
TEST = Path("src/test/java") / JAVA
DOC_ASSETS = {".md", ".png", ".pdf", ".drawio"}
SHARED = {"common", "config", "architecture", "integration"}
INTEGRATION_OWNERS = {
    # Dedicated infrastructure probes run on direct changes and full builds only.
    "PoolPressureIntegrationTest": set(),
    "BrokerRecoveryIntegrationTest": set(),
    "CombinedPressureIntegrationTest": set(),
    "PrometheusScrapeIntegrationTest": set(),
    "CommerceOwnershipMigrationIntegrationTest": set(),
    "StockRestoreIntegrationTest": {"catalog", "inventory", "notification", "outbox", "shipping", "merchant", "order"},
    "IntegrationSchemaValidationSmokeTest": set(),
    "MerchantFoundationIntegrationTest": {"merchant"},
    "MerchantMembershipIntegrationTest": {"merchant"},
    "MerchantMembershipInvitationIntegrationTest": {"merchant"},
    "MerchantMembershipLifecycleIntegrationTest": {"merchant"},
    "NotificationRecoveryIntegrationTest": {"notification", "audit", "payment", "order"},
    "NotificationRetryProcessorIntegrationTest": {"notification", "audit", "order"},
    "OrderOutboxHappyPathIntegrationTest": {"order", "payment", "outbox", "infrastructure", "settlement"},
    "OutboxRetryDeadLetterIntegrationTest": {"outbox", "infrastructure", "admin"},
    "ProviderCredentialReferenceIntegrationTest": {"merchant", "payment"},
    "TenantCatalogSkuIntegrationTest": {"catalog", "merchant"},
    "TenantStockShortageIntegrationTest": {"inventory", "order", "catalog", "merchant", "outbox"},
    "TenantStockBalanceIntegrationTest": {"inventory", "catalog", "merchant"},
    "TenantStockReservationIntegrationTest": {"inventory", "order", "catalog", "merchant"},
    "SyntheticPaymentCallbackIntegrationTest": {"payment"},
    "TenantOrderCommandIntegrationTest": {"order", "merchant"},
    "TenantOrderQueryIntegrationTest": {"order", "merchant"},
    "OidcApplicationIntegrationTest": {"catalog", "security", "admin", "order", "notification", "outbox", "merchant"},
    "TenantDownstreamStatusIntegrationTest": {"orchestration", "order", "settlement", "notification", "payment"},
    "TenantNotificationManualReviewIntegrationTest": {"notification", "merchant"},
    "TenantNotificationRecipientBindingIntegrationTest": {"notification", "merchant"},
    "TenantNotificationWorkerIntegrationTest": {"notification", "merchant"},
    "TenantPaymentApprovalIntegrationTest": {"payment", "orchestration", "order", "outbox", "audit", "inventory", "catalog", "shipping", "merchant"},
    "TenantPaymentApprovalRequestIntegrationTest": {"payment", "orchestration", "order", "merchant"},
    "TenantPaymentPreparationIntegrationTest": {"payment", "orchestration", "order", "audit"},
    "StockRecoveryWebhookIntegrationTest": {"admin", "audit", "inventory", "catalog", "order", "merchant",
                                            "outbox", "infrastructure", "notification"},
    "StockWebhookIntegrationTest": {"inventory", "catalog", "order", "merchant", "notification"},
    "TenantStockDeliveryIntegrationTest": {"inventory", "catalog", "order", "merchant", "outbox", "notification", "infrastructure"},
    "TenantSettlementLeaseIntegrationTest": {"outbox", "infrastructure", "admin", "order", "settlement", "inventory"},
}


def is_document(path):
    return path in {"README.md", "HELP.md", "AGENTS.md", "CLAUDE.md", ".github/pull_request_template.md"} or (
        Path(path).is_relative_to("docs") and Path(path).suffix in DOC_ASSETS
    )


def dependents(root):
    graph = {}
    for descriptor in sorted((root / MAIN).glob("*/package-info.java")):
        source = descriptor.read_text()
        match = re.search(r"allowedDependencies\s*=\s*\{([^}]*)\}", source)
        if not match:
            raise ValueError(f"Missing dependency declaration: {descriptor}")
        graph[descriptor.parent.name] = set(re.findall(r'"([a-z]+)(?:::.*?)?"', match.group(1) or ""))
    if not graph or any(dependencies - graph.keys() for dependencies in graph.values()):
        raise ValueError("Incomplete Modulith dependency graph")
    return graph


def test_classes(root):
    units, integrations = {}, {}
    for file in sorted((root / TEST).rglob("*.java")):
        source = file.read_text()
        if not re.search(r"@(?:Test|ParameterizedTest|RepeatedTest|TestFactory|TestTemplate)\b", source):
            continue
        relative = file.relative_to(root / TEST)
        qualified = f"{PACKAGE}." + ".".join(relative.with_suffix("").parts)
        if re.search(r'@Tag\(\s*"integration"\s*\)', source):
            integrations[file.stem] = qualified
        else:
            units[relative] = qualified
    if set(integrations) != INTEGRATION_OWNERS.keys():
        raise ValueError("Integration ownership needs review for added, removed or renamed tests")
    return units, integrations


def classify(paths, root=Path(".")):
    paths = list(paths)
    checks = Path("ops/observability")
    python_only = {Path("scripts/slo.py"), Path("scripts/test_slo.py")}
    backend = [p for p in paths if Path(p) not in python_only and not Path(p).is_relative_to(checks)]
    plan = backend_plan(backend, root)
    if TEST / "integration/PoolPressureIntegrationTest.java" in map(Path, paths):
        plan["soak_seconds"] = 300
    if plan["mode"] == "docs" and len(backend) != len(paths):
        plan["mode"] = "scoped"
    if any(Path(p).is_relative_to(checks) or Path(p).name in {
            "LoopbackMetrics.java", "ci_scope.py", "test_observability.py"} for p in paths):
        if plan["mode"] == "docs":
            plan["mode"] = "scoped"
        plan["observability"] = True
    return plan


def backend_plan(paths, root):
    changed = [Path(path) for path in paths if not is_document(path)
               and not Path(path).is_relative_to("frontend")
               and str(path) != ".github/workflows/frontend.yml"]
    if not changed:
        return {"mode": "docs", "modules": [], "test": [], "integrationTest": []}

    full = {"mode": "full", "modules": [], "test": [], "integrationTest": []}
    try:
        graph = dependents(root)
        units, integrations = test_classes(root)
    except ValueError as exc:
        print(f"Full verification: {exc}")
        return full

    production, direct_units, direct_integrations = set(), set(), set()
    for path in changed:
        if path.is_relative_to(MAIN):
            parts = path.relative_to(MAIN).parts
            if (len(parts) < 2 or parts[0] in SHARED or parts[0] not in graph
                    or path.suffix != ".java" or path.name == "package-info.java"):
                return full
            production.add(parts[0])
        elif path.is_relative_to(TEST):
            relative = path.relative_to(TEST)
            if relative in units and (root / path).is_file():
                direct_units.add(units[relative])
            elif (root / path).is_file() and integrations.get(path.stem) == (
                f"{PACKAGE}." + ".".join(relative.with_suffix("").parts)
            ):
                direct_integrations.add(integrations[path.stem])
            else:
                return full
        else:
            return full

    impacted = set(production)
    while True:
        callers = {module for module, dependencies in graph.items() if dependencies & impacted}
        if callers <= impacted:
            break
        impacted.update(callers)

    selected_units = direct_units | {
        name for path, name in units.items() if path.parts[0] in impacted
    }
    selected_units.add(f"{PACKAGE}.architecture.ModulithArchitectureTest")
    if impacted:
        selected_units.add(f"{PACKAGE}.CommerceOrchestrationBackendApplicationTests")
    selected_integrations = direct_integrations | {
        integrations[name] for name, owners in INTEGRATION_OWNERS.items() if owners & impacted
    }
    return {"mode": "scoped", "modules": sorted(impacted),
            "test": sorted(selected_units), "integrationTest": sorted(selected_integrations)}


def report_restore(suites):
    """Publish only validated numeric samples from the successful Gradle suite."""
    suite = suites.get(f"{PACKAGE}.integration.StockRestoreIntegrationTest")
    if suite is None:
        return
    rows = []
    trials = []
    for output in suite.iter("system-out"):
        for line in (output.text or "").splitlines():
            if line.startswith("RESTORE_V44 "):
                if not re.fullmatch(r"RESTORE_V44(?: [0-9]{1,19}){5}", line):
                    raise SystemExit("Malformed V44 restore sample")
                rows.append(tuple(map(int, line.split()[1:])))
            elif line.startswith("RECOVERY_V46 "):
                if not re.fullmatch(r"RECOVERY_V46(?: [0-9]{1,19}){5}", line):
                    raise SystemExit("Malformed V46 recovery sample")
                trials.append(tuple(map(int, line.split()[1:])))
    trials.sort()
    if [row[0] for row in trials] != [1, 2, 3] or any(
            min(cutover, dump, restore) <= 0 or total < dump + restore
            for _, cutover, dump, restore, total in trials):
        raise SystemExit("Expected three complete V46 recovery trials")
    rows.sort()
    if [row[0] for row in rows] != [1, 10001] or any(row[1] == 0 for row in rows):
        raise SystemExit("Expected one V44 archive sample per queue load")
    report = [
        "### V44 isolated restore (one sample per load)",
        "",
        "| Pending failures | Archive bytes | pg_dump ms | pg_restore ms | Non-loopback TX bytes during restore |",
        "|---:|---:|---:|---:|---:|",
        *("| " + " | ".join(map(str, row)) + " |" for row in rows),
    ]
    report.extend([
        "",
        "### V46 isolated database rehearsal (milliseconds)",
        "",
        "| Trial | Upgrade to write | Dump | Restore | Dump through verified write |",
        "|---:|---:|---:|---:|---:|",
        *("| " + " | ".join(map(str, row)) + " |" for row in trials),
    ])
    table = "\n".join(report) + "\n"
    print(table, end="", flush=True)
    if summary := os.environ.get("GITHUB_STEP_SUMMARY"):
        with Path(summary).open("a", encoding="utf-8") as stream:
            stream.write(table)


# Each sample is emitted by a dedicated test. Do not publish arbitrary test output.
PROBES = (
    ("config.JvmPressureTest", "PROBE_JVM", "heap_before_KiB heap_high_KiB rss_KiB gc_count gc_ms batch_p95_us batch_p99_us"),
    ("config.SchedulerPressureTest", "PROBE_SCHED", "normal_us blocked_us isolated_us recovery_us busy_us window_us"),
    ("integration.PoolPressureIntegrationTest", "PROBE_DB", "normal_p95_us saturated_p95_us recovery_p95_us peak_waiters final_active final_waiters"),
    ("integration.BrokerRecoveryIntegrationTest", "PROBE_KAFKA", "records baseline_us paused_us recovery_us resumed_us"),
    ("integration.CombinedPressureIntegrationTest", "PROBE_COMBINED", "records paused_us db_batch_us peak_waiters recovery_us final_lag heap_before_KiB heap_after_KiB gc_count gc_ms"),
    ("integration.PoolPressureIntegrationTest", "PROBE_SOAK",
     "elapsed_ms queries heap_before_KiB heap_peak_KiB heap_after_KiB gc_count gc_ms "
     "peak_threads peak_active peak_waiters final_active final_waiters recovery_p95_us"),
)


def report_probes(suites):
    lines = []
    for suffix, marker, labels in PROBES:
        suite = suites.get(f"{PACKAGE}.{suffix}")
        if suite is None:
            continue
        fields = labels.split()
        samples = [line for output in suite.iter("system-out")
                   for line in (output.text or "").splitlines() if line.startswith(marker + " ")]
        expected = 3 if marker == "PROBE_COMBINED" else 1
        pattern = marker + r"(?: [0-9]{1,19}){%d}" % len(fields)
        if len(samples) != expected or not all(re.fullmatch(pattern, row) for row in samples):
            raise SystemExit(f"Expected {expected} valid {marker} samples")
        lines.extend([f"### {marker}", "", "| " + " | ".join(fields) + " |",
                      "|" + "---:|" * len(fields)])
        lines.extend("| " + " | ".join(row.split()[1:]) + " |" for row in samples)
        lines.append("")
    if lines:
        table = "\n".join(lines) + "\n"
        print(table, end="", flush=True)
        if summary := os.environ.get("GITHUB_STEP_SUMMARY"):
            with Path(summary).open("a", encoding="utf-8") as stream:
                stream.write(table)


def run(profile, plan):
    if profile == "test" and plan.get("observability"):
        subprocess.run(["python3", "ops/observability/smoke.py"], check=True)
    selected = plan[profile]
    if plan["mode"] == "docs" or (plan["mode"] == "scoped" and not selected):
        return
    command = ["./gradlew", "--no-daemon", "--stacktrace", "--no-parallel", profile]
    for name in selected:
        command += ["--tests", name]
    env = os.environ.copy()
    if profile == "integrationTest" and "soak_seconds" in plan:
        env.setdefault("COMMERCE_SOAK_SECONDS", str(plan["soak_seconds"]))
    subprocess.run(command, check=True, env=env)

    results = Path("build/test-results") / profile
    suites = {suite.attrib["name"]: suite for path in sorted(results.glob("TEST-*.xml"))
              for suite in [ET.parse(path).getroot()]}
    missing = set(selected) - suites.keys()
    if not suites or missing:
        raise SystemExit(f"{profile}: missing XML results for {sorted(missing) or 'entire suite'}")
    totals = {key: sum(int(suite.attrib[key]) for suite in suites.values())
              for key in ("tests", "failures", "errors", "skipped")}
    print(f"{profile}: {len(suites)} suites, {totals}", flush=True)
    if not totals["tests"] or any(totals[key] for key in ("failures", "errors", "skipped")):
        raise SystemExit(f"{profile}: incomplete or failed verification")
    report_probes(suites)
    if profile == "integrationTest":
        report_restore(suites)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("command", choices=("plan", "test", "integrationTest"))
    parser.add_argument("--full", action="store_true")
    args = parser.parse_args()
    plan_file = Path("build/ci-plan.json")
    if args.command != "plan":
        run(args.command, json.loads(plan_file.read_text()))
        return
    if args.full:
        plan = {"mode": "full", "modules": [], "test": [], "integrationTest": [], "observability": True}
    else:
        changed = subprocess.check_output(
            ["git", "diff", "--no-renames", "--name-only", "-z", "HEAD^1", "HEAD"]
        ).decode("utf-8", errors="surrogateescape").split("\0")
        plan = classify(filter(None, changed))
    summary = json.dumps(plan, indent=2)
    print(summary)
    plan_file.parent.mkdir(parents=True, exist_ok=True)
    plan_file.write_text(summary + "\n")
    if output := os.environ.get("GITHUB_OUTPUT"):
        integration = plan["mode"] == "full" or bool(plan["integrationTest"])
        with open(output, "a", encoding="utf-8") as stream:
            print(f"mode={plan['mode']}\nintegration={str(integration).lower()}", file=stream)
    if output := os.environ.get("GITHUB_STEP_SUMMARY"):
        with open(output, "a", encoding="utf-8") as stream:
            print(f"### CI scope\n\n\x60\x60\x60json\n{summary}\n\x60\x60\x60", file=stream)


if __name__ == "__main__":
    main()
