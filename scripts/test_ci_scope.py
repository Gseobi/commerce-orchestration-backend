import unittest

from ci_scope import MAIN, TEST, PACKAGE, classify


class ScopeTests(unittest.TestCase):
    def test_frontend_does_not_expand_backend_scope(self):
        ui = ["frontend/src/main.tsx", ".github/workflows/frontend.yml"]
        for module in ("catalog", "payment", "inventory", "shipping", "notification"):
            path = str(MAIN / module / "service/Change.java")
            self.assertEqual(classify([path, *ui]), classify([path]))
        self.assertEqual(classify(["build.gradle", *ui])["mode"], "full")

    def test_documentation_and_diagrams_skip_gradle(self):
        self.assertEqual(classify(["README.md", "CLAUDE.md", "docs/runbook.md", "docs/diagram.drawio"])["mode"], "docs")

    def test_executable_operational_assets_and_mixed_prs_are_checked(self):
        for path in ("docs/sql/outbox-operations.sql", "docs/openapi/openapi.yaml",
                     ".github/workflows/ci.yml", "build.gradle", "compose.yaml", "scripts/check-local-readiness.sh",
                     "src/main/resources/db/migration/V24__migration.sql"):
            with self.subTest(path=path):
                self.assertEqual(classify(["README.md", path])["mode"], "full")

    def test_catalog_includes_its_integration_suite(self):
        plan = classify([str(MAIN / "catalog/service/TenantCatalogService.java")])
        self.assertIn("catalog", plan["modules"])
        self.assertIn(f"{PACKAGE}.integration.TenantCatalogSkuIntegrationTest", plan["integrationTest"])
        self.assertIn(f"{PACKAGE}.architecture.ModulithArchitectureTest", plan["test"])

    def test_payment_includes_dependents_but_excludes_catalog(self):
        plan = classify([str(MAIN / "payment/service/PaymentService.java")])
        self.assertTrue({"payment", "order", "orchestration", "security"} <= set(plan["modules"]))
        self.assertNotIn("catalog", plan["modules"])
        self.assertIn(f"{PACKAGE}.security.OidcApplicationIntegrationTest", plan["integrationTest"])
        self.assertNotIn(f"{PACKAGE}.integration.TenantCatalogSkuIntegrationTest", plan["integrationTest"])

    def test_catalog_changes_include_line_order_verification(self):
        plan = classify([str(MAIN / "catalog/service/TenantCatalogService.java")])
        self.assertIn("order", plan["modules"])
        self.assertIn(f"{PACKAGE}.integration.TenantOrderCommandIntegrationTest", plan["integrationTest"])

    def test_unit_only_change_does_not_start_docker(self):
        plan = classify([str(TEST / "merchant/entity/MerchantTest.java")])
        self.assertEqual(plan["integrationTest"], [])
        self.assertIn(f"{PACKAGE}.merchant.entity.MerchantTest", plan["test"])

    def test_tagged_test_only_runs_that_integration_class(self):
        plan = classify([str(TEST / "integration/TenantCatalogSkuIntegrationTest.java")])
        self.assertEqual(plan["integrationTest"], [f"{PACKAGE}.integration.TenantCatalogSkuIntegrationTest"])

    def test_inventory_selects_stock_and_order_integration_suites(self):
        plan = classify([str(MAIN / "inventory/service/TenantStockBalanceService.java")])
        self.assertTrue({"inventory", "order"} <= set(plan["modules"]))
        self.assertNotIn("catalog", plan["modules"])
        self.assertTrue({
            f"{PACKAGE}.integration.TenantOrderCommandIntegrationTest",
            f"{PACKAGE}.integration.TenantStockBalanceIntegrationTest",
            f"{PACKAGE}.integration.TenantStockReservationIntegrationTest",
        } <= set(plan["integrationTest"]))
        self.assertIn(f"{PACKAGE}.architecture.ModulithArchitectureTest", plan["test"])

    def test_catalog_change_also_checks_inventory(self):
        plan = classify([str(MAIN / "catalog/service/TenantCatalogService.java")])
        self.assertIn("inventory", plan["modules"])
        self.assertIn(f"{PACKAGE}.integration.TenantStockBalanceIntegrationTest", plan["integrationTest"])

    def test_shared_unknown_or_deleted_test_falls_back_to_full(self):
        for path in (MAIN / "common/error/BusinessException.java", MAIN / "catalog/package-info.java",
                     MAIN / "future/NewModule.java", TEST / "integration/TestcontainersIntegrationSupport.java",
                     TEST / "catalog/RemovedTest.java"):
            with self.subTest(path=path):
                self.assertEqual(classify([str(path)])["mode"], "full")


if __name__ == "__main__":
    unittest.main()
