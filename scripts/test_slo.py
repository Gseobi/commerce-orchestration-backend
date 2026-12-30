import unittest

from slo import BUDGET, EXPECTED, INTERVAL, WINDOW, evaluate

TARGET = "127.0.0.1:9464"


def query(values):
    metric = {"__name__": "up", "job": "commerce", "instance": TARGET}
    return {"status": "success", "data": {"resultType": "matrix", "result": [
        {"metric": metric, "values": values}]}}


class ScrapeDrill(unittest.TestCase):
    def test_budget_counts_missing_and_failed_scrapes_together(self):
        values = [[i * INTERVAL, "1"] for i in range(BUDGET + 1, EXPECTED + 1)]
        result = evaluate(query(values), TARGET, WINDOW)
        self.assertEqual((result["missing"], result["remaining"], result["gate"]), (161, 0, "pass"))
        values[0][1] = "0"
        breached = evaluate(query(values), TARGET, WINDOW)
        self.assertTrue(breached["healthy_now"])
        self.assertEqual((breached["remaining"], breached["gate"]), (-1, "hold"))

    def test_outage_and_recovery(self):
        values = [[i * INTERVAL, "1"] for i in range(1, EXPECTED + 1)]
        values[-1][1] = "0"
        for step in range(4):
            end = WINDOW + step * INTERVAL
            report = evaluate(query(values), TARGET, end)
            self.assertTrue(report["slo_met"])
            self.assertEqual(report["gate"], "pass" if step == 3 else "hold")
            values.pop(0)
            values.append([end + INTERVAL, "1"])

    def test_deleted_target_stale_and_gapped_samples(self):
        response = query([])
        response["data"]["result"] = []
        self.assertEqual(evaluate(response, TARGET, WINDOW)["missing"], EXPECTED)
        for stamps in ((15, 30, 45), (WINDOW - 60, WINDOW - 15, WINDOW)):
            result = evaluate(query([[s, "1"] for s in stamps]), TARGET, WINDOW)
            self.assertFalse(result["healthy_now"])

    def test_ambiguous_or_invalid_inputs_fail_closed(self):
        for samples in ([[15, "1"], [15, "1"]], [[0, "1"]], [[WINDOW + 1, "1"]], [[15, "NaN"]]):
            with self.assertRaises(ValueError):
                evaluate(query(samples), TARGET, WINDOW)
        with self.assertRaises(ValueError):
            evaluate(query([[WINDOW - 2, "1"], [WINDOW - 1, "1"], [WINDOW, "1"]]), TARGET, WINDOW)
        with self.assertRaises(ValueError):
            evaluate(query([]), "other", WINDOW)
        response = query([])
        response["data"]["result"] *= 2
        with self.assertRaises(ValueError):
            evaluate(response, TARGET, WINDOW)
