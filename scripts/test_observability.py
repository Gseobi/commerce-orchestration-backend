import json
import re
import unittest
from pathlib import Path

from ci_scope import MAIN, TEST, classify


class ObservabilityTests(unittest.TestCase):
    def test_combined_probe_runs_on_direct_change_only_or_full(self):
        name = "CombinedPressureIntegrationTest"
        plan = classify([str(TEST / "integration" / (name + ".java"))])
        self.assertEqual([s.split(".")[-1] for s in plan["integrationTest"]], [name])
        catalog = classify([str(MAIN / "catalog/service/TenantCatalogService.java")])
        self.assertFalse(any(s.endswith(name) for s in catalog["integrationTest"]))

    def test_queries_use_exported_series(self):
        root = Path("ops/observability")
        dashboard = json.loads((root / "grafana.json").read_text())
        panels = dashboard["panels"]
        self.assertEqual(len({p["id"] for p in panels}), 8)
        rules = (root / "rules.yml").read_text()
        cases = (root / "rules-test.yml").read_text()
        names = re.findall(r"- alert: (\w+)", rules)
        self.assertEqual(len(set(names)), 5)
        for name in names:
            expected = 3 if name in {"CommerceScrapeDown", "CommerceKafkaPublishFailures"} else 5
            self.assertEqual(cases.count("alertname: " + name), expected)
        queries = [t["expr"] for p in panels for t in p["targets"]]
        for expr in queries:
            self.assertIn('job="commerce"', expr)
        metrics = r"\bcommerce_[a-z_]+"
        source = (MAIN / "config/LoopbackMetrics.java").read_text()
        self.assertEqual(set(re.findall(metrics, rules + "\n".join(queries))),
                         set(re.findall(metrics, source)))

    def test_smoke_scope(self):
        rules = "ops/observability/rules.yml"
        plan = classify([rules])
        self.assertTrue(plan["observability"])
        self.assertEqual(plan["mode"], "scoped")
        self.assertEqual(plan["test"] + plan["integrationTest"], [])
        mixed = classify([rules, "build.gradle"])
        self.assertTrue(mixed["observability"])
        self.assertEqual(mixed["mode"], "full")
        self.assertNotIn("observability", classify(["build.gradle"]))
