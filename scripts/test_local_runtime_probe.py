import unittest
from unittest.mock import patch
import local_runtime_probe as probe


class ProbeTest(unittest.TestCase):
    def test_percentiles_and_errors(self):
        result = probe.summarize([(200, n) for n in range(1, 100)] + [(0, 100)])
        self.assertEqual(result, dict(samples=100, failed=1, median_ms=50.5, p95_ms=95, p99_ms=99))

    @patch("local_runtime_probe.http.client.HTTPConnection")
    def test_redirect_is_not_followed(self, connect):
        connect.return_value.getresponse.return_value.status = 302
        self.assertEqual(probe.request(8080)[0], 302)
        connect.assert_called_once_with("127.0.0.1", 8080, timeout=3)
        connect.return_value.request.assert_called_once_with("GET", "/actuator/health")
        connect.return_value.close.assert_called_once()

    @patch("local_runtime_probe.http.client.HTTPConnection")
    def test_timeout(self, connect):
        connect.return_value.request.side_effect = TimeoutError()
        self.assertEqual(probe.request(8080)[0], 0)
        connect.return_value.close.assert_called_once()
