import io
import os
import tempfile
import unittest
import xml.etree.ElementTree as ET
from contextlib import redirect_stdout
from pathlib import Path
from unittest.mock import patch

from ci_scope import PACKAGE, report_restore


class RestoreReportTests(unittest.TestCase):
    small = "RESTORE_V44 1 456 20 51 0"
    large = "RESTORE_V44 10001 987 40 99 12"

    def suites(self, *lines):
        suite = ET.Element("testsuite")
        ET.SubElement(suite, "system-out").text = "\n".join(lines)
        return {f"{PACKAGE}.integration.StockRestoreIntegrationTest": suite}

    def test_summary_appends_only_numeric_samples_and_logs_them(self):
        with tempfile.TemporaryDirectory() as directory, redirect_stdout(io.StringIO()) as log:
            summary = Path(directory) / "summary"
            summary.write_text("existing\n")
            with patch.dict(os.environ, GITHUB_STEP_SUMMARY=str(summary)):
                report_restore(self.suites("unrelated output", self.large, self.small))
            self.assertEqual("existing\n" + log.getvalue(), summary.read_text())
            self.assertIn("| 1 | 456 | 20 | 51 | 0 |", log.getvalue())
            self.assertIn("| 10001 | 987 | 40 | 99 | 12 |", log.getvalue())
            self.assertNotIn("unrelated", log.getvalue())

    def test_missing_duplicate_or_untrusted_values_fail(self):
        for row in ("", self.small, self.large + " injected", "RESTORE_V44 10001 0 1 2 3"):
            with self.subTest(row=row), self.assertRaises(SystemExit):
                report_restore(self.suites(self.small, row))

    def test_unrelated_scoped_run_needs_no_restore_samples(self):
        report_restore({})
