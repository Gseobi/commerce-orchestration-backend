import io
import os
import unittest
import xml.etree.ElementTree as ET
from contextlib import redirect_stdout
from unittest.mock import patch

from ci_scope import PACKAGE, TEST, classify, report_probes


class RuntimeSummaryTests(unittest.TestCase):
    soak = "PROBE_SOAK 5000 41 10 11 10 0 0 4 2 2 0 0 500"

    def emit(self, *lines, name="PoolPressureIntegrationTest"):
        suite = ET.Element("testsuite")
        ET.SubElement(suite, "system-out").text = "\n".join(lines)
        with patch.dict(os.environ, GITHUB_STEP_SUMMARY=""), redirect_stdout(io.StringIO()) as log:
            report_probes({f"{PACKAGE}.integration.{name}": suite})
            return log.getvalue()

    def test_only_numeric_fields_are_emitted(self):
        table = self.emit(self.soak, "PROBE_DB 11 120 10 4 0 0")
        self.assertNotIn("unrelated", table)
        self.assertIn("| 11 | 120 | 10 | 4 | 0 | 0 |", table)

    def test_missing_duplicate_and_invalid_samples_rejected(self):
        sample = "PROBE_DB 11 120 10 4 0 0"
        for rows in [(), (sample, sample), (sample + " extra",), ("PROBE_DB 1",)]:
            with self.subTest(rows=rows), self.assertRaises(SystemExit):
                self.emit(self.soak, *rows)

    def test_direct_probe_changes_only_select_the_changed_integration(self):
        for name in ["PoolPressureIntegrationTest", "BrokerRecoveryIntegrationTest"]:
            plan = classify([str(TEST / "integration" / (name + ".java"))])
            self.assertEqual(plan["integrationTest"], [f"{PACKAGE}.integration.{name}"])

    def test_three_combined_trials_required(self):
        sample = "PROBE_COMBINED 100 10 20 4 300 0 100 110 0 0"
        name = "CombinedPressureIntegrationTest"
        self.assertEqual(self.emit(*([sample] * 3), name=name).count("| 100 | 10 |"), 3)
        for rows in [[sample] * 2, [sample] * 4, [sample, sample, sample + " extra"]]:
            with self.assertRaises(SystemExit):
                self.emit(*rows, name=name)

    def test_pool_report_requires_both_measurements(self):
        db = "PROBE_DB 11 120 10 4 0 0"
        for rows in [(db,), (db, self.soak, self.soak), (db, self.soak + " extra")]:
            with self.assertRaises(SystemExit):
                self.emit(*rows)

    def test_soak_and_slo_scope(self):
        pool = TEST / "integration/PoolPressureIntegrationTest.java"
        self.assertEqual(classify([str(pool)])["soak_seconds"], 300)
        self.assertNotIn("soak_seconds", classify(["build.gradle"]))
        plan = classify(["scripts/slo.py", "scripts/test_slo.py"])
        self.assertEqual(plan["mode"], "scoped")
        self.assertFalse(plan.get("observability"))
        self.assertEqual(plan["test"] + plan["integrationTest"], [])
        self.assertEqual(classify(["scripts/slo.py", "build.gradle"])["mode"], "full")
