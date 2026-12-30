package io.github.gseobi.commerce.orchestration.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.gseobi.commerce.orchestration.auth.controller.AuthController;
import io.github.gseobi.commerce.orchestration.catalog.api.TenantCatalogApplication;
import io.github.gseobi.commerce.orchestration.integration.TestcontainersIntegrationSupport;
import io.github.gseobi.commerce.orchestration.inventory.api.TenantStockBalances;
import io.github.gseobi.commerce.orchestration.inventory.api.TenantStockShortages;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantApplication;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantMembershipInvitations;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantRegistrationCommand;
import io.github.gseobi.commerce.orchestration.merchant.api.StoreRegistrationCommand;
import io.github.gseobi.commerce.orchestration.merchant.api.StoreView;
import io.github.gseobi.commerce.orchestration.merchant.entity.MembershipRole;
import io.github.gseobi.commerce.orchestration.merchant.entity.MerchantMembership;
import io.github.gseobi.commerce.orchestration.merchant.repository.MerchantMembershipRepository;
import io.github.gseobi.commerce.orchestration.merchant.repository.MerchantRepository;
import io.github.gseobi.commerce.orchestration.order.api.CreateTenantLineOrderCommand;
import io.github.gseobi.commerce.orchestration.order.api.CreateTenantOrderCommand;
import io.github.gseobi.commerce.orchestration.order.api.TenantOrderCommands;
import io.github.gseobi.commerce.orchestration.outbox.api.TenantSettlementEvent;
import io.github.gseobi.commerce.orchestration.order.api.OrderRecovery;
import io.github.gseobi.commerce.orchestration.merchant.api.RecoveryDecision;
import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.context.ApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

@Tag("integration")
@ActiveProfiles("integration-test")
@SpringBootTest(properties = {"app.security.mode=oidc", "app.security.jwt.secret=",
        "app.usage.krw-per-order=2", "app.usage.krw-per-event=3"})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class OidcApplicationIntegrationTest extends TestcontainersIntegrationSupport {
    private static final TestJwksServer FIXTURE = fixture();
    private static final String INVITATION_PATH = "/api/merchants/{merchantId}/membership-invitations/accept";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private ApplicationContext context;
    @Autowired
    private MerchantApplication merchants;
    @Autowired
    private MerchantMembershipInvitations invitations;
    @Autowired
    private MerchantMembershipRepository memberships;
    @Autowired
    private MerchantRepository merchantRepository;
    @Autowired
    private TenantOrderCommands orders;
    @Autowired
    private JdbcTemplate jdbc;

    private static TestJwksServer fixture() {
        try {
            return new TestJwksServer();
        } catch (Exception exception) {
            throw new IllegalStateException("Cannot start test JWKS", exception);
        }
    }

    @DynamicPropertySource
    static void oidcProperties(DynamicPropertyRegistry registry) {
        registry.add("app.security.oidc.issuer", FIXTURE::issuer);
        registry.add("app.security.oidc.audience", () -> "commerce-api");
        registry.add("app.security.oidc.jwk-set-uri", () -> FIXTURE.properties(
                java.time.Duration.ofMinutes(5), java.time.Duration.ofSeconds(1)).jwkSetUri());
    }

    @AfterAll
    static void closeFixture() {
        FIXTURE.close();
    }

    @Test
    void oidcBootContextHasNoDemoBeansOrDemoSigningSecretRequirement() {
        assertThat(context.getBeansOfType(JwtTokenProvider.class)).isEmpty();
        assertThat(context.getBeansOfType(JwtAuthenticationFilter.class)).isEmpty();
        assertThat(context.getBeansOfType(AuthController.class)).isEmpty();
        assertThat(context.getBeansOfType(org.springframework.security.web.SecurityFilterChain.class)).hasSize(1);
    }

    @Test
    void validTokenStillCannotAccessLegacyBusinessOrAdminApis() throws Exception {
        String token = FIXTURE.token(FIXTURE.claims().claim("roles", java.util.List.of("ROLE_ADMIN"))
                .claim("merchantId", 1).build(), FIXTURE.key, "at+jwt");
        for (String path : java.util.List.of("/api/orders/1", "/api/admin/notification-events/retry-due", "/actuator/env")) {
            assertThat(mvc.perform(get(path).header("Authorization", "Bearer " + token))
                    .andReturn().getResponse().getStatus()).isEqualTo(403);
        }
        assertThat(mvc.perform(post("/api/auth/token").header("Authorization", "Bearer " + token))
                .andReturn().getResponse().getStatus()).isEqualTo(403);
    }

    @Test
    void invalidIdAndMalformedSubjectTokensReturnSanitized401() throws Exception {
        for (String token : java.util.List.of("invalid", FIXTURE.tokenWithRawClaim("sub", 123),
                FIXTURE.token(FIXTURE.claims().build(), FIXTURE.key, "JWT"))) {
            var response = mvc.perform(get("/api/orders/1").header("Authorization", "Bearer " + token))
                    .andReturn().getResponse();
            assertThat(response.getStatus()).isEqualTo(401);
            assertThat(response.getContentAsString()).doesNotContain(token, "Bearer", "claims");
        }
    }

    @Test
    void noAuthenticationSurvivesIntoNextRequest() throws Exception {
        assertThat(mvc.perform(get("/api/orders/1").header("Authorization", "Bearer " + FIXTURE.token()))
                .andReturn().getResponse().getStatus()).isEqualTo(403);
        assertThat(mvc.perform(get("/api/orders/1")).andReturn().getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    void webhookReviewIsReadOnlyScopedAndRedacted(@Autowired TenantCatalogApplication catalog,
            @Autowired TenantStockBalances balances, @Autowired TenantStockShortages shortages) throws Exception {
        var first = store("FIRST");
        var second = store("SECOND");
        member(first, "actor-1", MembershipRole.VIEWER);
        for (var shop : java.util.List.of(first, second)) {
            long merchant = shop.merchantId();
            long product = catalog.registerProduct(merchant, "Shirt");
            long sku = catalog.registerSku(merchant, product, "SKU-1", new BigDecimal("10.00"), "KRW");
            balances.open(merchant, shop.id(), sku, 2);
            shortages.configure(merchant, shop.id(), sku, 1);
            orders.createLineOrder(merchant, java.util.UUID.randomUUID(), new CreateTenantLineOrderCommand(
                    shop.id(), "fixture", java.util.List.of(new CreateTenantLineOrderCommand.Item(sku, 1))));
        }
        jdbc.update("""
                insert into stock_shortage_notification_inbox (movement_id, status, attempts, failure_code)
                select movement_id, 'REVIEW', 1, 'OUTCOME_UNKNOWN' from inventory_shortage_events
                """);
        Long id = jdbc.queryForObject("select movement_id from inventory_shortage_events where merchant_id = ?",
                Long.class, first.merchantId());
        String url = "/api/merchants/" + first.merchantId() + "/stock-webhooks/manual-review";
        String auth = "Bearer " + FIXTURE.token();
        mvc.perform(get(url)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/merchants/" + second.merchantId() + "/stock-webhooks/manual-review")
                .header("Authorization", auth)).andExpect(status().isForbidden());
        mvc.perform(get(url).header("Authorization", auth)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].movementId").value(id))
                .andExpect(jsonPath("$.data[0].attempts").value(1))
                .andExpect(jsonPath("$.data[0].status").value("REVIEW"))
                .andExpect(jsonPath("$.data[0].failureCode").value("OUTCOME_UNKNOWN"))
                .andExpect(jsonPath("$.data[0].destinationHash").doesNotExist());
        mvc.perform(get(url).param("afterMovementId", id.toString()).header("Authorization", auth))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data").isEmpty());
        mvc.perform(get(url).param("afterMovementId", "-1").header("Authorization", auth))
                .andExpect(status().isBadRequest());
        mvc.perform(post(url).header("Authorization", auth)).andExpect(status().isForbidden());
        jdbc.update("update stock_shortage_notification_inbox set failure_code = 'internal-detail'");
        mvc.perform(get(url).header("Authorization", auth)).andExpect(jsonPath("$.data[0].failureCode").value("UNKNOWN"));
        String target = url + "/" + id + "/acknowledge";
        mvc.perform(post(target).header("Authorization", auth)).andExpect(status().isForbidden());
        member(first, "actor-2", MembershipRole.OPERATOR);
        String operator = "Bearer " + FIXTURE.token(FIXTURE.claims().subject("actor-2").build(), FIXTURE.key, "at+jwt");
        Long foreignId = jdbc.queryForObject("select movement_id from inventory_shortage_events where merchant_id = ?",
                Long.class, second.merchantId());
        mvc.perform(post(url + "/" + foreignId + "/acknowledge").header("Authorization", operator))
                .andExpect(status().isConflict());
        mvc.perform(post(target).header("Authorization", operator)).andExpect(status().isNoContent());
        mvc.perform(post(target).header("Authorization", operator)).andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("select actor_id from stock_webhook_review_acknowledgments", String.class))
                .isEqualTo(TrustedActorResolver.actorId(FIXTURE.issuer(), "actor-2"));
        assertThat(jdbc.queryForObject("select status from stock_shortage_notification_inbox where movement_id = ?",
                String.class, id)).isEqualTo("REVIEW");
        mvc.perform(get(url).header("Authorization", auth)).andExpect(jsonPath("$.data").isEmpty());
        jdbc.update("update stock_shortage_notification_inbox set status = 'ACCEPTED'");
        mvc.perform(post(target).header("Authorization", operator)).andExpect(status().isConflict());
        mvc.perform(get(url).header("Authorization", auth)).andExpect(jsonPath("$.data").isEmpty());
    }

    @Test
    void offerReadIncludesDisabledSkusAndIsScopedToMerchant(@Autowired TenantCatalogApplication catalog)
            throws Exception {
        var first = store("FIRST");
        var second = store("SECOND");
        long merchant = first.merchantId();
        long sku = catalog.registerSku(merchant, catalog.registerProduct(merchant, "Shirt"),
                "SKU-1", new BigDecimal("10.00"), "KRW");
        member(first, "actor-1", MembershipRole.VIEWER);
        String token = "Bearer " + FIXTURE.token();
        String suffix = "/catalog/skus/" + sku + "/offer";
        String url = "/api/merchants/" + merchant + suffix;
        String other = "/api/merchants/" + second.merchantId() + suffix;
        mvc.perform(get(url)).andExpect(status().isUnauthorized());
        mvc.perform(get(other).header("Authorization", token)).andExpect(status().isForbidden());
        member(second, "actor-1", MembershipRole.VIEWER);
        mvc.perform(get(other).header("Authorization", token)).andExpect(status().isBadRequest());
        mvc.perform(get(url).header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.sellable").value(true));
        catalog.updateSkuOffer(merchant, sku, new BigDecimal("12.25"), "USD", false, 0);
        mvc.perform(get(url).header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.sellable").value(false))
                .andExpect(jsonPath("$.data.currency").value("USD"))
                .andExpect(jsonPath("$.data.unitPrice").value(12.25));
    }

    @Test
    void decisionHistoryIsScopedPagedAndRedacted(@Autowired OrderRecovery recovery) throws Exception {
        var shop = store("FIRST");
        var other = store("SECOND");
        long merchant = shop.merchantId();
        member(shop, "actor-1", MembershipRole.VIEWER);
        member(shop, "actor-2", MembershipRole.OPERATOR);
        String actor = TrustedActorResolver.actorId(FIXTURE.issuer(), "actor-2");
        String viewer = "Bearer " + FIXTURE.token();
        long order = tenantOrder(shop);
        String suffix = "/orders/" + order + "/recovery-decisions";
        String url = "/api/merchants/" + merchant + suffix;
        String foreign = "/api/merchants/" + other.merchantId() + suffix;
        mvc.perform(get(url)).andExpect(status().isUnauthorized());
        mvc.perform(get(foreign).header("Authorization", viewer)).andExpect(status().isForbidden());
        member(other, "actor-1", MembershipRole.VIEWER);
        mvc.perform(get(foreign).header("Authorization", viewer)).andExpect(status().isNotFound());
        mvc.perform(get(url).header("Authorization", viewer)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isEmpty());
        recovery.assess(merchant, actor, order, RecoveryDecision.Failure.PAYMENT_UNCERTAIN, 0, false);
        recovery.assess(merchant, actor, order, RecoveryDecision.Failure.WEBHOOK_UNCERTAIN, 1, false);
        recovery.assess(merchant, actor, tenantOrder(shop), RecoveryDecision.Failure.UNKNOWN, 0, false);
        mvc.perform(get(url).header("Authorization", viewer).param("limit", "1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].failure").value("WEBHOOK_UNCERTAIN"))
                .andExpect(jsonPath("$.data[0].policyVersion").value(0))
                .andExpect(jsonPath("$.data[0].actorId").doesNotExist());
        long cursor = recovery.history(merchant, actor, order, null, 1).getFirst().id();
        mvc.perform(get(url).header("Authorization", viewer).param("before", Long.toString(cursor)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].failure").value("PAYMENT_UNCERTAIN"));
        mvc.perform(get(url).header("Authorization", viewer).param("limit", "101")).andExpect(status().isBadRequest());
        mvc.perform(get(url).header("Authorization", viewer).param("before", "0")).andExpect(status().isBadRequest());
    }

    @Test
    void isolatesDailyUsageAndPublishesHoursWithVersionChecks(
            @Autowired io.github.gseobi.commerce.orchestration.merchant.api.OrderHours hours) throws Exception {
        var shop = store("FIRST");
        var other = store("SECOND");
        deadLetter(shop);
        deadLetter(other);
        member(shop, "actor-1", MembershipRole.OPERATOR);
        member(shop, "actor-2", MembershipRole.VIEWER);
        String operator = "Bearer " + FIXTURE.token();
        String viewer = "Bearer " + FIXTURE.token(FIXTURE.claims().subject("actor-2").build(), FIXTURE.key, "at+jwt");
        String base = "/api/merchants/" + shop.merchantId();
        String url = base + "/order-hours";
        String body = """
                {"version":0,"enabled":true,"days":["MONDAY"],"opens":"09:00","closes":"18:00","holidays":[]}
                """;
        mvc.perform(get(base + "/usage").header("Authorization", viewer)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.orders").value(1)).andExpect(jsonPath("$.data.events").value(1))
                .andExpect(jsonPath("$.data.payloadBytes").value(2)).andExpect(jsonPath("$.data.estimatedKrw").value("5"));
        for (String suffix : java.util.List.of("/usage", "/order-hours")) {
            mvc.perform(get("/api/merchants/" + other.merchantId() + suffix).header("Authorization", operator))
                    .andExpect(status().isForbidden());
        }
        mvc.perform(get(url).header("Authorization", viewer)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version").value(0));
        mvc.perform(put(url).header("Authorization", viewer).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
        mvc.perform(put(url).header("Authorization", operator).contentType(MediaType.APPLICATION_JSON)
                .content(body.replace("MONDAY", "INVALID"))).andExpect(status().isBadRequest());
        mvc.perform(put(url).header("Authorization", operator).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.version").value(1));
        mvc.perform(put(url).header("Authorization", operator).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isConflict());
        mvc.perform(get(url).header("Authorization", viewer)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.days[0]").value("MONDAY"));
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> hours.requireOpen(shop.merchantId(),
                "UTC", java.time.Instant.parse("2026-12-29T10:00:00Z")))
                .isInstanceOf(io.github.gseobi.commerce.orchestration.common.error.BusinessException.class);
    }

    @Test
    void publishesOnlyCurrentRecoveryPolicyForAuthorizedMerchant() throws Exception {
        var first = store("FIRST");
        var second = store("SECOND");
        member(first, "actor-1", MembershipRole.OPERATOR);
        member(first, "actor-2", MembershipRole.VIEWER);
        String operator = "Bearer " + FIXTURE.token();
        String viewer = "Bearer " + FIXTURE.token(FIXTURE.claims().subject("actor-2").build(), FIXTURE.key, "at+jwt");
        String url = "/api/merchants/" + first.merchantId() + "/recovery-policy";
        String other = "/api/merchants/" + second.merchantId() + "/recovery-policy";
        String body = """
                {"version":0,"maxSettlementRetries":2}
                """;
        mvc.perform(get(url)).andExpect(status().isUnauthorized());
        mvc.perform(get(url).header("Authorization", viewer)).andExpect(status().isNoContent());
        mvc.perform(put(other).header("Authorization", operator).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
        mvc.perform(put(url).header("Authorization", viewer).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
        for (String invalid : java.util.List.of("{}", body.replace(":2", ":-1"), body.replace(":2", ":1.1"),
                body.replace(":2", ":2147483648"), body.replace(":0", ":0,\"version\":0"), body + "{}")) {
            mvc.perform(put(url).header("Authorization", operator).contentType(MediaType.APPLICATION_JSON).content(invalid))
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(put(url).header("Authorization", operator).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isNoContent());
        mvc.perform(put(url).header("Authorization", operator).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("RECOVERY_POLICY_CONFLICT"));
        mvc.perform(get(url).header("Authorization", viewer)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version").value(1))
                .andExpect(jsonPath("$.data.maxSettlementRetries").value(2));
        member(second, "actor-1", MembershipRole.VIEWER);
        mvc.perform(get(other).header("Authorization", operator)).andExpect(status().isNoContent());
    }

    @Test
    void registerAndManageMerchantProduct(@Autowired TenantCatalogApplication catalog,
            @Autowired TenantStockBalances balances) throws Exception {
        var shop = store("FIRST");
        long merchant = shop.merchantId();
        member(shop, "actor-1", MembershipRole.OPERATOR);
        member(shop, "actor-2", MembershipRole.VIEWER);
        String operator = "Bearer " + FIXTURE.token();
        String viewer = "Bearer " + FIXTURE.token(FIXTURE.claims().subject("actor-2").build(), FIXTURE.key, "at+jwt");
        String products = "/api/merchants/" + merchant + "/catalog/products";
        String body = """
                {"name":"Bag","code":"BAG-1","unitPrice":5000,"currency":"KRW"}
                """;
        mvc.perform(post(products).header("Authorization", viewer).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
        mvc.perform(post(products).header("Authorization", operator).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk());
        mvc.perform(post(products).header("Authorization", operator).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest());
        var item = catalog.search(merchant, "BAG-1", 0).items().getFirst();
        String product = products + "/" + item.productId();
        String rename = """
                {"previousName":"Bag","name":"Tote"}
                """;
        mvc.perform(put(product + "/name").header("Authorization", operator)
                .contentType(MediaType.APPLICATION_JSON).content(rename)).andExpect(status().isNoContent());
        mvc.perform(put(product + "/name").header("Authorization", operator)
                .contentType(MediaType.APPLICATION_JSON).content(rename)).andExpect(status().isConflict());
        mvc.perform(post(product + "/skus").header("Authorization", operator)
                .contentType(MediaType.APPLICATION_JSON).content("""
                        {"code":"BAG-2","unitPrice":6000,"currency":"KRW"}
                        """)).andExpect(status().isOk());
        assertThat(catalog.search(merchant, "Tote", 0).items()).hasSize(2);
        String stock = path(shop) + "/skus/" + item.skuId() + "/balance";
        mvc.perform(post(stock).header("Authorization", operator).contentType(MediaType.APPLICATION_JSON)
                .content("{\"initialOnHand\":5}")).andExpect(status().isNoContent());
        mvc.perform(post(stock).header("Authorization", operator).contentType(MediaType.APPLICATION_JSON)
                .content("{\"initialOnHand\":9}")).andExpect(status().isBadRequest());
        String changes = path(shop) + "/skus/" + item.skuId() + "/adjustments";
        String adjustment = """
                {"reference":"IN-1","kind":"IN","quantity":2,"expected":5}
                """;
        mvc.perform(post(changes).header("Authorization", viewer).contentType(MediaType.APPLICATION_JSON)
                .content(adjustment)).andExpect(status().isForbidden());
        mvc.perform(post(changes).header("Authorization", operator).contentType(MediaType.APPLICATION_JSON)
                .content(adjustment)).andExpect(status().isNoContent());
        mvc.perform(get(changes).header("Authorization", viewer)).andExpect(status().isOk());
        assertThat(balances.find(merchant, shop.id(), Long.parseLong(item.skuId())).orElseThrow().onHand()).isEqualTo(7);
    }

    @Test
    void offerWriteRequiresCurrentVersionAndOperator(@Autowired TenantCatalogApplication catalog) throws Exception {
        var shop = store("FIRST");
        long merchant = shop.merchantId();
        long sku = catalog.registerSku(merchant, catalog.registerProduct(merchant, "Shirt"),
                "SKU-1", new BigDecimal("10.00"), "KRW");
        member(shop, "actor-1", MembershipRole.OPERATOR);
        member(shop, "actor-2", MembershipRole.VIEWER);
        String operator = "Bearer " + FIXTURE.token();
        String viewer = "Bearer " + FIXTURE.token(FIXTURE.claims().subject("actor-2").build(), FIXTURE.key, "at+jwt");
        String url = "/api/merchants/" + merchant + "/catalog/skus/" + sku + "/offer";
        String body = """
                {"unitPrice":15.25,"currency":"USD","sellable":false,"version":0}
                """;
        mvc.perform(put(url).header("Authorization", viewer).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
        for (String bad : java.util.List.of("{}", body.replace("15.25", "0"), body.replace("false", "1"),
                body.replace(":0}", ":0,\"version\":0}"))) {
            mvc.perform(put(url).header("Authorization", operator).contentType(MediaType.APPLICATION_JSON).content(bad))
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(put(url).header("Authorization", operator).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isNoContent());
        mvc.perform(put(url).header("Authorization", operator).contentType(MediaType.APPLICATION_JSON)
                .content(body.replace("15.25", "20"))).andExpect(status().isConflict());
        mvc.perform(get(url).header("Authorization", viewer)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version").value(1))
                .andExpect(jsonPath("$.data.unitPrice").value(15.25));
    }

    @Test
    void shortageThresholdRequiresWriteAndPreservesHistory(@Autowired TenantCatalogApplication catalog,
            @Autowired TenantStockBalances balances, @Autowired TenantStockShortages shortages) throws Exception {
        var store = store("FIRST");
        long merchant = store.merchantId();
        long product = catalog.registerProduct(merchant, "Shirt");
        long sku = catalog.registerSku(merchant, product, "SKU-1", new BigDecimal("10.00"), "KRW");
        assertThat(balances.open(merchant, store.id(), sku, 2)).isTrue();
        member(store, "actor-1", MembershipRole.OPERATOR);
        member(store, "actor-2", MembershipRole.VIEWER);
        String operator = "Bearer " + FIXTURE.token();
        String viewer = "Bearer " + FIXTURE.token(FIXTURE.claims().subject("actor-2").build(), FIXTURE.key, "at+jwt");
        String suffix = "/skus/" + sku + "/shortage-threshold";
        String url = path(store) + suffix;
        String body = "{\"threshold\":1}";
        mvc.perform(get(url)).andExpect(status().isUnauthorized());
        mvc.perform(put(path(store("SECOND")) + suffix).header("Authorization", operator)
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isForbidden());
        mvc.perform(put(url).header("Authorization", viewer).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
        for (String invalid : java.util.List.of("{}", "{\"threshold\":-1}", "{\"threshold\":1.5}",
                "{\"threshold\":9223372036854775808}", "{\"threshold\":0,\"threshold\":1}")) {
            mvc.perform(put(url).header("Authorization", operator).contentType(MediaType.APPLICATION_JSON)
                    .content(invalid)).andExpect(status().isBadRequest());
        }
        mvc.perform(get(url).header("Authorization", viewer)).andExpect(status().isNotFound());
        for (int value : new int[]{0, 1, 1}) {
            mvc.perform(put(url).header("Authorization", operator).contentType(MediaType.APPLICATION_JSON)
                    .content("{\"threshold\":" + value + "}"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.threshold").value(value));
        }
        mvc.perform(delete(url).header("Authorization", viewer)).andExpect(status().isForbidden());
        mvc.perform(get(url).header("Authorization", viewer)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.threshold").value(1));
        orders.createLineOrder(merchant, java.util.UUID.randomUUID(), new CreateTenantLineOrderCommand(
                store.id(), "fixture", java.util.List.of(new CreateTenantLineOrderCommand.Item(sku, 1))));
        mvc.perform(delete(url).header("Authorization", operator)).andExpect(status().isNoContent());
        mvc.perform(delete(url).header("Authorization", operator)).andExpect(status().isNoContent());
        mvc.perform(get(url).header("Authorization", viewer)).andExpect(status().isNotFound());
        assertThat(shortages.history(merchant, store.id(), sku, 0, 10)).hasSize(1);
    }

    @Test
    void shortageHistoryRequiresReadMembershipAndUsesExclusiveCursor(
            @Autowired TenantCatalogApplication catalog, @Autowired TenantStockBalances balances,
            @Autowired TenantStockShortages shortages) throws Exception {
        var store = store("FIRST");
        long merchant = store.merchantId();
        long product = catalog.registerProduct(merchant, "Shirt");
        long sku = catalog.registerSku(merchant, product, "SKU-1", new BigDecimal("10.00"), "KRW");
        assertThat(balances.open(merchant, store.id(), sku, 2)).isTrue();
        assertThat(shortages.configure(merchant, store.id(), sku, 1)).isTrue();
        var order = orders.createLineOrder(merchant, java.util.UUID.randomUUID(),
                new CreateTenantLineOrderCommand(store.id(), "fixture",
                        java.util.List.of(new CreateTenantLineOrderCommand.Item(sku, 1))));
        long movement = shortages.history(merchant, store.id(), sku, 0, 1).getFirst().movementId();
        String url = path(store) + "/skus/" + sku + "/shortages";
        String auth = "Bearer " + FIXTURE.token();
        mvc.perform(get(url)).andExpect(status().isUnauthorized());
        mvc.perform(get(url).header("Authorization", auth)).andExpect(status().isForbidden());
        member(store, "actor-1", MembershipRole.VIEWER);
        mvc.perform(get(url).header("Authorization", auth).param("limit", "1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].orderId").value(order.order().orderId()))
                .andExpect(jsonPath("$.data[0].availableAfter").value(1));
        mvc.perform(get(url).header("Authorization", auth).param("afterMovementId", Long.toString(movement)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data").isEmpty());
        for (String limit : java.util.List.of("0", "101", "invalid")) {
            mvc.perform(get(url).header("Authorization", auth).param("limit", limit))
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(post(url).header("Authorization", auth)).andExpect(status().isForbidden());
    }

    @Test
    void availabilityTracksReservationsAndCurrentThresholdWithoutRewritingHistory(
            @Autowired TenantCatalogApplication catalog, @Autowired TenantStockBalances balances,
            @Autowired TenantStockShortages shortages) throws Exception {
        var shop = store("FIRST");
        long merchant = shop.merchantId();
        long sku = catalog.registerSku(merchant, catalog.registerProduct(merchant, "Shirt"),
                "SKU-1", BigDecimal.TEN, "KRW");
        String url = path(shop) + "/skus/" + sku + "/availability";
        String token = "Bearer " + FIXTURE.token();
        mvc.perform(get(url)).andExpect(status().isUnauthorized());
        mvc.perform(get(url).header("Authorization", token)).andExpect(status().isForbidden());
        member(shop, "actor-1", MembershipRole.VIEWER);
        mvc.perform(get(url).header("Authorization", token)).andExpect(status().isNotFound());
        balances.open(merchant, shop.id(), sku, 2);
        shortages.configure(merchant, shop.id(), sku, 1);
        var order = orders.createLineOrder(merchant, java.util.UUID.randomUUID(),
                new CreateTenantLineOrderCommand(shop.id(), "fixture",
                        java.util.List.of(new CreateTenantLineOrderCommand.Item(sku, 1))));
        mvc.perform(get(url).header("Authorization", token)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.onHand").value(2)).andExpect(jsonPath("$.data.reserved").value(1))
                .andExpect(jsonPath("$.data.available").value(1)).andExpect(jsonPath("$.data.threshold").value(1))
                .andExpect(jsonPath("$.data.shortage").value(true));
        orders.cancelCreated(merchant, order.order().orderId());
        mvc.perform(get(url).header("Authorization", token)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.available").value(2)).andExpect(jsonPath("$.data.shortage").value(false));
        shortages.disable(merchant, shop.id(), sku);
        mvc.perform(get(url).header("Authorization", token)).andExpect(jsonPath("$.data.threshold").doesNotExist())
                .andExpect(jsonPath("$.data.shortage").value(false));
        assertThat(shortages.history(merchant, shop.id(), sku, 0, 100)).hasSize(1);
    }

    @ParameterizedTest
    @EnumSource(MembershipRole.class)
    void activeViewerAndOperatorCanReadOnlyTheirMerchantStore(MembershipRole role) throws Exception {
        StoreView store = store("FIRST");
        member(store, "actor-1", role);
        mvc.perform(get(path(store)).header("Authorization", "Bearer " + FIXTURE.token()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.success").value(true))
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
                .andExpect(jsonPath("$.code").value("SUCCESS"))
                .andExpect(jsonPath("$.data.id").value(store.id()))
                .andExpect(jsonPath("$.data.merchantId").value(store.merchantId()))
                .andExpect(jsonPath("$.data.code").value("STORE"))
                .andExpect(jsonPath("$.data.timezone").value("Asia/Seoul"))
                .andExpect(jsonPath("$.data.recoveryPolicy").value("MANUAL_REVIEW"))
                .andExpect(jsonPath("$.data.actorId").doesNotExist())
                .andExpect(jsonPath("$.data.version").doesNotExist());
    }

    @Test
    void missingMembershipAndUnknownMerchantHaveSameSanitizedForbiddenResponse() throws Exception {
        StoreView store = store("FIRST");
        String token = FIXTURE.token();
        String denied = mvc.perform(get(path(store)).header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.data").isEmpty())
                .andReturn().getResponse().getContentAsString();
        String unknown = mvc.perform(get("/api/merchants/999999/stores/999999")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden()).andReturn().getResponse().getContentAsString();
        assertThat(unknown).isEqualTo(denied);
    }

    @Test
    void crossMerchantPathIsForbiddenAndForeignStoreIdIsNotFound() throws Exception {
        StoreView first = store("FIRST");
        StoreView second = store("SECOND");
        member(first, "actor-1", MembershipRole.OPERATOR);
        String token = FIXTURE.token();
        mvc.perform(get(path(second)).header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mvc.perform(get("/api/merchants/" + first.merchantId() + "/stores/" + second.id())
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("STORE_NOT_FOUND"))
                .andExpect(jsonPath("$.data").isEmpty());
    }

    @Test
    void nonexistentStoreIsNotFoundOnlyAfterMembershipAuthorization() throws Exception {
        StoreView store = store("FIRST");
        member(store, "actor-1", MembershipRole.VIEWER);
        mvc.perform(get("/api/merchants/" + store.merchantId() + "/stores/999999")
                        .header("Authorization", "Bearer " + FIXTURE.token()))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("STORE_NOT_FOUND"));
    }

    @Test
    void revocationIsEffectiveOnNextHttpRequestWithSameToken() throws Exception {
        StoreView store = store("FIRST");
        var membership = member(store, "actor-1", MembershipRole.OPERATOR);
        String token = FIXTURE.token();
        mvc.perform(get(path(store)).header("Authorization", "Bearer " + token)).andExpect(status().isOk());
        membership.revoke();
        memberships.saveAndFlush(membership);
        mvc.perform(get(path(store)).header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.data").isEmpty());
    }

    @Test
    void suspendedMerchantDeniesOtherwiseActiveMember() throws Exception {
        StoreView store = store("FIRST");
        member(store, "actor-1", MembershipRole.VIEWER);
        var merchant = merchantRepository.findById(store.merchantId()).orElseThrow();
        merchant.suspend();
        merchantRepository.saveAndFlush(merchant);
        mvc.perform(get(path(store)).header("Authorization", "Bearer " + FIXTURE.token()))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    void tokenRolesAndRequestIdentitySelectorsCannotImpersonateMember() throws Exception {
        StoreView store = store("FIRST");
        member(store, "actor-1", MembershipRole.OPERATOR);
        String spoof = FIXTURE.token(FIXTURE.claims().subject("outsider")
                .claim("roles", java.util.List.of("ROLE_ADMIN", "OPERATOR"))
                .claim("scope", "merchant:read").claim("merchantId", store.merchantId())
                .claim("actorId", TrustedActorResolver.actorId(FIXTURE.issuer(), "actor-1")).build(),
                FIXTURE.key, "at+jwt");
        mvc.perform(get(path(store)).header("Authorization", "Bearer " + spoof)
                        .header("X-Actor-Id", TrustedActorResolver.actorId(FIXTURE.issuer(), "actor-1"))
                        .header("X-Merchant-Id", store.merchantId())
                        .param("actorId", "actor-1").param("merchantId", store.merchantId().toString())
                        .contentType("application/json").content("{\"actorId\":\"actor-1\"}"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.data").isEmpty());
    }

    @Test
    void tokenAndTenantContextDoNotSurviveNextRequest() throws Exception {
        StoreView first = store("FIRST");
        StoreView second = store("SECOND");
        member(first, "actor-1", MembershipRole.VIEWER);
        member(second, "actor-2", MembershipRole.OPERATOR);
        String firstToken = FIXTURE.token();
        String secondToken = FIXTURE.token(FIXTURE.claims().subject("actor-2").build(), FIXTURE.key, "at+jwt");
        mvc.perform(get(path(first)).header("Authorization", "Bearer " + firstToken)).andExpect(status().isOk());
        mvc.perform(get(path(first)).header("Authorization", "Bearer " + secondToken))
                .andExpect(status().isForbidden());
        mvc.perform(get(path(second)).header("Authorization", "Bearer " + secondToken)).andExpect(status().isOk());
        mvc.perform(get(path(second))).andExpect(status().isUnauthorized());
        mvc.perform(get(path(first)).header("Authorization", "Bearer " + firstToken)).andExpect(status().isOk());
    }

    @Test
    void missingAndInvalidTokenCannotReachStoreEndpoint() throws Exception {
        StoreView store = store("FIRST");
        member(store, "actor-1", MembershipRole.OPERATOR);
        mvc.perform(get(path(store))).andExpect(status().isUnauthorized());
        for (String token : java.util.List.of("invalid", FIXTURE.tokenWithRawClaim("sub", 123),
                FIXTURE.token(FIXTURE.claims().build(), FIXTURE.key, "JWT"),
                FIXTURE.token(FIXTURE.claims().expirationTime(java.util.Date.from(java.time.Instant.now().minusSeconds(120)))
                        .build(), FIXTURE.key, "at+jwt"),
                FIXTURE.token(FIXTURE.claims().issuer("https://other.example").build(), FIXTURE.key, "at+jwt"))) {
            mvc.perform(get(path(store)).header("Authorization", "Bearer " + token))
                    .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHORIZED"))
                    .andExpect(jsonPath("$.data").isEmpty());
        }
    }

    @Test
    void unimplementedMerchantRoutesAndWriteMethodsStayClosedEvenForOperator() throws Exception {
        StoreView store = store("FIRST");
        member(store, "actor-1", MembershipRole.OPERATOR);
        String token = FIXTURE.token();
        mvc.perform(post(path(store)).header("Authorization", "Bearer " + token)).andExpect(status().isForbidden());
        for (var method : java.util.List.of(org.springframework.http.HttpMethod.HEAD,
                org.springframework.http.HttpMethod.OPTIONS, org.springframework.http.HttpMethod.PUT,
                org.springframework.http.HttpMethod.PATCH, org.springframework.http.HttpMethod.DELETE)) {
            mvc.perform(request(method, path(store)).header("Authorization", "Bearer " + token))
                    .andExpect(status().isForbidden());
        }
        for (String path : java.util.List.of("/api/merchants", "/api/merchants/" + store.merchantId() + "/stores",
                path(store) + "/extra")) {
            mvc.perform(get(path).header("Authorization", "Bearer " + token)).andExpect(status().isForbidden());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "not-a-number", "9223372036854775808"})
    void invalidStoreIdentifiersReturnSanitizedBadRequest(String storeId) throws Exception {
        StoreView store = store("FIRST");
        member(store, "actor-1", MembershipRole.VIEWER);
        mvc.perform(get("/api/merchants/" + store.merchantId() + "/stores/" + storeId)
                        .header("Authorization", "Bearer " + FIXTURE.token()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("BAD_REQUEST"))
                .andExpect(jsonPath("$.data").isEmpty());
    }

    @Test
    void merchantSettlementDeadLetterHttpChecksMembershipVersionAndAudit() throws Exception {
        StoreView first = store("FIRST");
        StoreView second = store("SECOND");
        var viewer = member(first, "actor-1", MembershipRole.VIEWER);
        member(first, "actor-2", MembershipRole.OPERATOR);
        long outboxId = deadLetter(first);
        long foreignOutboxId = deadLetter(second);
        String collection = "/api/merchants/" + first.merchantId() + "/settlement-dead-letters";
        String target = collection + "/" + outboxId + "/requeue";
        String viewerToken = "Bearer " + FIXTURE.token();
        String operatorToken = "Bearer " + FIXTURE.token(
                FIXTURE.claims().subject("actor-2").build(), FIXTURE.key, "at+jwt");

        mvc.perform(get(collection)).andExpect(status().isUnauthorized());
        mvc.perform(get(collection).header("Authorization", viewerToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].outboxId").value(outboxId))
                .andExpect(jsonPath("$.data[0].version").value(3))
                .andExpect(jsonPath("$.data[0].failureCode").value("Timeout"))
                .andExpect(jsonPath("$.data[0].payload").doesNotExist());
        mvc.perform(get(collection).param("afterOutboxId", Long.toString(outboxId))
                        .header("Authorization", viewerToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(0));
        mvc.perform(post(target).param("expectedVersion", "3").header("Authorization", viewerToken))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/merchants/" + second.merchantId() + "/settlement-dead-letters")
                        .header("Authorization", operatorToken))
                .andExpect(status().isForbidden());
        mvc.perform(post(collection + "/" + foreignOutboxId + "/requeue")
                        .param("expectedVersion", "3").header("Authorization", operatorToken))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("TENANT_SETTLEMENT_REQUEUE_CONFLICT"));
        mvc.perform(post(target).header("Authorization", operatorToken)).andExpect(status().isBadRequest());
        mvc.perform(post(target).param("expectedVersion", "2").header("Authorization", operatorToken))
                .andExpect(status().isConflict());
        mvc.perform(post(target).param("expectedVersion", "3").header("Authorization", operatorToken))
                .andExpect(status().isNoContent());
        mvc.perform(post(target).param("expectedVersion", "3").header("Authorization", operatorToken))
                .andExpect(status().isConflict());
        viewer.revoke();
        memberships.saveAndFlush(viewer);
        mvc.perform(get(collection).header("Authorization", viewerToken)).andExpect(status().isForbidden());
        assertThat(jdbc.queryForObject("select status from outbox_events where id = ?", String.class, outboxId))
                .isEqualTo("READY");
        assertThat(jdbc.queryForObject("select status from outbox_events where id = ?", String.class, foreignOutboxId))
                .isEqualTo("DEAD_LETTER");
        assertThat(jdbc.queryForObject("""
                select count(*) from audit_logs where action = 'TENANT_SETTLEMENT_REQUEUED' and merchant_id = ?
                """, Long.class, first.merchantId())).isOne();
    }

    @Test
    void merchantStockShortageDeadLetterHttpChecksMembershipVersionAndAudit() throws Exception {
        StoreView first = store("FIRST");
        StoreView second = store("SECOND");
        var viewer = member(first, "actor-1", MembershipRole.VIEWER);
        member(first, "actor-2", MembershipRole.OPERATOR);
        long outboxId = deadLetter(first);
        long foreignOutboxId = deadLetter(second);
        jdbc.update("""
                update outbox_events set topic = 'commerce.tenant.stock.shortage', event_type = 'TENANT_STOCK_SHORTAGE'
                where id in (?, ?)
                """, outboxId, foreignOutboxId);
        long settlementId = deadLetter(first);
        String collection = "/api/merchants/" + first.merchantId() + "/stock-shortage-dead-letters";
        String target = collection + "/" + outboxId + "/requeue";
        String viewerToken = "Bearer " + FIXTURE.token();
        String operatorToken = "Bearer " + FIXTURE.token(
                FIXTURE.claims().subject("actor-2").build(), FIXTURE.key, "at+jwt");

        mvc.perform(get(collection)).andExpect(status().isUnauthorized());
        mvc.perform(get(collection).header("Authorization", viewerToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].outboxId").value(outboxId))
                .andExpect(jsonPath("$.data[0].version").value(3))
                .andExpect(jsonPath("$.data[0].failureCode").value("Timeout"))
                .andExpect(jsonPath("$.data[0].payload").doesNotExist());
        mvc.perform(get(collection).param("afterOutboxId", Long.toString(outboxId))
                        .header("Authorization", viewerToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(0));
        mvc.perform(post(target).param("expectedVersion", "3").header("Authorization", viewerToken))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/merchants/" + second.merchantId() + "/stock-shortage-dead-letters")
                        .header("Authorization", operatorToken))
                .andExpect(status().isForbidden());
        mvc.perform(post(collection + "/" + foreignOutboxId + "/requeue")
                        .param("expectedVersion", "3").header("Authorization", operatorToken))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("TENANT_STOCK_SHORTAGE_REQUEUE_CONFLICT"));
        mvc.perform(post(collection + "/" + settlementId + "/requeue").param("expectedVersion", "3")
                .header("Authorization", operatorToken)).andExpect(status().isConflict());
        mvc.perform(post(target).header("Authorization", operatorToken)).andExpect(status().isBadRequest());
        mvc.perform(post(target).param("expectedVersion", "2").header("Authorization", operatorToken))
                .andExpect(status().isConflict());
        mvc.perform(post(target).param("expectedVersion", "3").header("Authorization", operatorToken))
                .andExpect(status().isNoContent());
        mvc.perform(post(target).param("expectedVersion", "3").header("Authorization", operatorToken))
                .andExpect(status().isConflict());
        viewer.revoke();
        memberships.saveAndFlush(viewer);
        mvc.perform(get(collection).header("Authorization", viewerToken)).andExpect(status().isForbidden());
        assertThat(jdbc.queryForObject("select status from outbox_events where id = ?", String.class, outboxId))
                .isEqualTo("READY");
        assertThat(jdbc.queryForObject("select status from outbox_events where id = ?", String.class, foreignOutboxId))
                .isEqualTo("DEAD_LETTER");
        assertThat(jdbc.queryForObject("""
                select count(*) from audit_logs where action = 'TENANT_STOCK_SHORTAGE_REQUEUED' and merchant_id = ?
                """, Long.class, first.merchantId())).isOne();
    }

    @Test
    void merchantOrderListUsesReadPermissionAndAnExclusiveCursor() throws Exception {
        StoreView shop = store("FIRST");
        StoreView other = store("SECOND");
        var viewer = member(shop, "actor-1", MembershipRole.VIEWER);
        String token = "Bearer " + FIXTURE.token();
        String path = "/api/merchants/" + shop.merchantId() + "/orders";
        mvc.perform(get(path)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/merchants/" + other.merchantId() + "/orders").header("Authorization", token))
                .andExpect(status().isForbidden());
        mvc.perform(get(path).param("before", "-1").header("Authorization", token))
                .andExpect(status().isBadRequest());
        long oldest = tenantOrder(shop);
        long cursor = tenantOrder(shop);
        for (int i = 0; i < 18; i++) tenantOrder(shop);
        long newest = tenantOrder(shop);
        tenantOrder(other);
        mvc.perform(get(path).header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
                .andExpect(jsonPath("$.data.items", org.hamcrest.Matchers.hasSize(20)))
                .andExpect(jsonPath("$.data.items[0]", org.hamcrest.Matchers.aMapWithSize(4)))
                .andExpect(jsonPath("$.data.items[0].orderId").value(Long.toString(newest)))
                .andExpect(jsonPath("$.data.items[0].totalAmount").isString())
                .andExpect(jsonPath("$.data.items[19].orderId").value(Long.toString(cursor)))
                .andExpect(jsonPath("$.data.next").value(Long.toString(cursor)));
        tenantOrder(shop);
        mvc.perform(get(path).param("before", Long.toString(cursor)).header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items", org.hamcrest.Matchers.hasSize(1)))
                .andExpect(jsonPath("$.data.items[0].orderId").value(Long.toString(oldest)))
                .andExpect(jsonPath("$.data.next").doesNotExist());
        viewer.revoke();
        memberships.saveAndFlush(viewer);
        mvc.perform(get(path).header("Authorization", token)).andExpect(status().isForbidden());
    }

    @Test
    void dashboardIsReadOnlyAndDistinguishesAnEmptyMerchantFromDeniedAccess() throws Exception {
        var shop = store("FIRST");
        var other = store("SECOND");
        tenantOrder(other);
        String token = "Bearer " + FIXTURE.token();
        String url = "/api/merchants/" + shop.merchantId() + "/dashboard";
        mvc.perform(get(url)).andExpect(status().isUnauthorized());
        mvc.perform(get(url).header("Authorization", token)).andExpect(status().isForbidden());
        var viewer = member(shop, "actor-1", MembershipRole.VIEWER);
        mvc.perform(get("/api/merchants/" + other.merchantId() + "/dashboard").header("Authorization", token))
                .andExpect(status().isForbidden());
        mvc.perform(post(url).header("Authorization", token)).andExpect(status().isForbidden());
        mvc.perform(get(url).header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
                .andExpect(jsonPath("$.data.merchantId").value(Long.toString(shop.merchantId())))
                .andExpect(jsonPath("$.data.asOf").isString())
                .andExpect(jsonPath("$.data.daily", org.hamcrest.Matchers.hasSize(0)))
                .andExpect(jsonPath("$.data.orders", org.hamcrest.Matchers.aMapWithSize(0)))
                .andExpect(jsonPath("$.data.payments", org.hamcrest.Matchers.aMapWithSize(0)))
                .andExpect(jsonPath("$.data.settlements", org.hamcrest.Matchers.aMapWithSize(0)))
                .andExpect(jsonPath("$.data.reservedUnits").value("0"))
                .andExpect(jsonPath("$.data.shortageCount").value(0));
        viewer.revoke();
        memberships.saveAndFlush(viewer);
        mvc.perform(get(url).header("Authorization", token)).andExpect(status().isForbidden());
    }

    @Test
    void dailyDashboardBoundsOrderDatesAndUsesOnlyTheLatestPaymentPerCurrency() throws Exception {
        var shop = store("FIRST");
        var other = store("OTHER");
        member(shop, "actor-1", MembershipRole.VIEWER);
        String url = "/api/merchants/" + shop.merchantId() + "/dashboard";
        String token = "Bearer " + FIXTURE.token();
        var today = java.util.Objects.requireNonNull(jdbc.queryForObject("select current_date", java.time.LocalDate.class));
        dailyOrder(other, 0, "USD", "99.99", "APPROVED");
        dailyOrder(shop, -1, "USD", "30.00", "APPROVED");
        dailyOrder(shop, 0, "USD", "1.09", "FAILED", "APPROVED");
        dailyOrder(shop, 0, "USD", "2.11", "APPROVED");
        dailyOrder(shop, 0, "USD", "8.00", "APPROVED", "CANCELLED");
        dailyOrder(shop, 0, "KRW", "10.00");
        for (int age : new int[] {6, 7, 29, 30, 89, 90}) {
            dailyOrder(shop, age, "KRW", "10.00", "APPROVED");
        }

        mvc.perform(get(url).header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.days").value(7))
                .andExpect(jsonPath("$.data.through").value(today.toString()))
                .andExpect(jsonPath("$.data.daily", org.hamcrest.Matchers.hasSize(3)))
                .andExpect(jsonPath("$.data.daily[0].date").value(today.minusDays(6).toString()))
                .andExpect(jsonPath("$.data.daily[0].approvedAmount").value("10.00"))
                .andExpect(jsonPath("$.data.daily[1].date").value(today.toString()))
                .andExpect(jsonPath("$.data.daily[1].currency").value("KRW"))
                .andExpect(jsonPath("$.data.daily[1].approvedCount").value(0))
                .andExpect(jsonPath("$.data.daily[1].approvedAmount").value("0.00"))
                .andExpect(jsonPath("$.data.daily[2].date").value(today.toString()))
                .andExpect(jsonPath("$.data.daily[2].currency").value("USD"))
                .andExpect(jsonPath("$.data.daily[2].orderCount").value(3))
                .andExpect(jsonPath("$.data.daily[2].approvedCount").value(2))
                .andExpect(jsonPath("$.data.daily[2].approvedAmount").value("3.20"));

        for (int days : new int[] {7, 30, 90}) {
            int size = switch (days) {
                case 7 -> 3;
                case 30 -> 5;
                default -> 7;
            };
            mvc.perform(get(url).param("days", Integer.toString(days)).header("Authorization", token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.days").value(days))
                    .andExpect(jsonPath("$.data.daily", org.hamcrest.Matchers.hasSize(size)))
                    .andExpect(jsonPath("$.data.daily[0].date").value(today.minusDays(days - 1).toString()));
        }
        for (String invalid : java.util.List.of("0", "-7", "14", "91", "invalid")) {
            mvc.perform(get(url).param("days", invalid).header("Authorization", token))
                    .andExpect(status().isBadRequest());
        }
    }

    private void dailyOrder(StoreView shop, int age, String currency, String amount, String... paymentStatuses) {
        BigDecimal total = new BigDecimal(amount);
        long orderId = orders.create(shop.merchantId(),
                new CreateTenantOrderCommand(shop.id(), "fixture", total, currency)).orderId();
        jdbc.update("update orders set created_at = current_date - cast(? as integer) where id = ?", age, orderId);
        for (String paymentStatus : paymentStatuses) {
            jdbc.update("""
                    insert into payments (merchant_id, order_id, ownership_mode, amount, status, created_at, updated_at)
                    values (?, ?, 'TENANT', ?, ?, current_timestamp, current_timestamp)
                    """, shop.merchantId(), orderId, total, paymentStatus);
        }
    }

    @Test
    void dashboardCountsAllOrdersAndOnlyTheLatestFinancialRecordsPerOrder() throws Exception {
        var shop = store("FIRST");
        var other = store("SECOND");
        member(shop, "actor-1", MembershipRole.VIEWER);
        long oldest = tenantOrder(shop);
        for (int i = 0; i < 20; i++) {
            tenantOrder(shop);
        }
        long foreign = tenantOrder(other);
        dashboardRecords(shop, oldest, "FAILED", "FAILED");
        dashboardRecords(shop, oldest, "READY", "REQUESTED");
        dashboardRecords(other, foreign, "FAILED", "FAILED");
        mvc.perform(get("/api/merchants/" + shop.merchantId() + "/dashboard")
                        .header("Authorization", "Bearer " + FIXTURE.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.orders.CREATED").value(21))
                .andExpect(jsonPath("$.data.payments", org.hamcrest.Matchers.aMapWithSize(2)))
                .andExpect(jsonPath("$.data.payments.READY").value(1))
                .andExpect(jsonPath("$.data.payments.NO_RECORD").value(20))
                .andExpect(jsonPath("$.data.settlements", org.hamcrest.Matchers.aMapWithSize(2)))
                .andExpect(jsonPath("$.data.settlements.REQUESTED").value(1))
                .andExpect(jsonPath("$.data.settlements.NO_RECORD").value(20));
    }

    private void dashboardRecords(StoreView shop, long orderId, String payment, String settlement) {
        jdbc.update("""
                insert into payments (merchant_id, order_id, ownership_mode, amount, status, created_at, updated_at)
                values (?, ?, 'TENANT', 10, ?, current_timestamp, current_timestamp)
                """, shop.merchantId(), orderId, payment);
        jdbc.update("""
                insert into settlements (merchant_id, order_id, ownership_mode, status, created_at, updated_at)
                values (?, ?, 'TENANT', ?, current_timestamp, current_timestamp)
                """, shop.merchantId(), orderId, settlement);
    }

    @Test
    void dashboardTracksReservedUnitsAndOnlyConfiguredShortagesUntilRelease(
            @Autowired TenantCatalogApplication catalog, @Autowired TenantStockBalances balances,
            @Autowired TenantStockShortages shortages) throws Exception {
        var shop = store("FIRST");
        long merchant = shop.merchantId();
        member(shop, "actor-1", MembershipRole.VIEWER);
        long sku = catalog.registerSku(merchant, catalog.registerProduct(merchant, "Shirt"),
                "SKU-1", BigDecimal.TEN, "KRW");
        long unconfigured = catalog.registerSku(merchant, catalog.registerProduct(merchant, "Bag"),
                "SKU-2", BigDecimal.TEN, "KRW");
        balances.open(merchant, shop.id(), unconfigured, 0);
        balances.open(merchant, shop.id(), sku, 3);
        shortages.configure(merchant, shop.id(), sku, 1);
        var order = orders.createLineOrder(merchant, java.util.UUID.randomUUID(),
                new CreateTenantLineOrderCommand(shop.id(), "fixture",
                        java.util.List.of(new CreateTenantLineOrderCommand.Item(sku, 2))));
        String url = "/api/merchants/" + merchant + "/dashboard";
        String token = "Bearer " + FIXTURE.token();
        mvc.perform(get(url).header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.reservedUnits").value("2"))
                .andExpect(jsonPath("$.data.shortageCount").value(1));
        orders.cancelCreated(merchant, order.order().orderId());
        mvc.perform(get(url).header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.reservedUnits").value("0"))
                .andExpect(jsonPath("$.data.shortageCount").value(0));
    }

    @Test
    void financialStatusIsReadOnlyTenantScopedAndRedacted() throws Exception {
        var shop = store("FIRST");
        var other = store("OTHER");
        member(shop, "actor-1", MembershipRole.VIEWER);
        long orderId = tenantOrder(shop);
        long foreign = tenantOrder(other);
        String token = "Bearer " + FIXTURE.token();
        String reservations = "/reservations";
        mvc.perform(get(orderPath(shop, orderId) + reservations).header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data").isEmpty());
        mvc.perform(get(orderPath(shop, foreign) + reservations).header("Authorization", token))
                .andExpect(status().isNotFound());
        String suffix = "/financial-status";
        String url = orderPath(shop, orderId) + suffix;
        mvc.perform(get(url)).andExpect(status().isUnauthorized());
        mvc.perform(get(orderPath(other, foreign) + suffix).header("Authorization", token))
                .andExpect(status().isForbidden());
        mvc.perform(get(orderPath(shop, foreign) + suffix).header("Authorization", token))
                .andExpect(status().isNotFound());
        mvc.perform(post(url).header("Authorization", token)).andExpect(status().isForbidden());
        mvc.perform(get(url).header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.orderId").value(Long.toString(orderId)))
                .andExpect(jsonPath("$.data.orderStatus").value("CREATED"))
                .andExpect(jsonPath("$.data.paymentStatus").doesNotExist())
                .andExpect(jsonPath("$.data.settlementStatus").doesNotExist());
        jdbc.update("""
                insert into payments (merchant_id, order_id, ownership_mode, amount, status, created_at, updated_at)
                values (?, ?, 'TENANT', 10, 'READY', current_timestamp, current_timestamp)
                """, shop.merchantId(), orderId);
        jdbc.update("""
                insert into settlements (merchant_id, order_id, ownership_mode, status, created_at, updated_at)
                values (?, ?, 'TENANT', 'REQUESTED', current_timestamp, current_timestamp)
                """, shop.merchantId(), orderId);
        mvc.perform(get(url).header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
                .andExpect(jsonPath("$.data", org.hamcrest.Matchers.aMapWithSize(4)))
                .andExpect(jsonPath("$.data.paymentStatus").value("READY"))
                .andExpect(jsonPath("$.data.settlementStatus").value("REQUESTED"));
    }

    @Test
    void merchantOrderDetailUsesReadMembershipAndHidesForeignOrLegacyOrders() throws Exception {
        StoreView first = store("FIRST");
        StoreView second = store("SECOND");
        var viewer = member(first, "actor-1", MembershipRole.VIEWER);
        long firstOrder = tenantOrder(first);
        long secondOrder = tenantOrder(second);
        long legacyOrder = java.util.Objects.requireNonNull(jdbc.queryForObject("""
                insert into orders (customer_id, total_amount, currency, status, created_at, updated_at)
                values ('legacy-fixture', 10, 'KRW', 'CREATED', current_timestamp, current_timestamp)
                returning id
                """, Long.class));
        String token = "Bearer " + FIXTURE.token();
        String target = orderPath(first, firstOrder);

        mvc.perform(get(target)).andExpect(status().isUnauthorized());
        mvc.perform(get(target).header("Authorization", "Bearer invalid"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get(target).header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
                .andExpect(jsonPath("$.data", org.hamcrest.Matchers.aMapWithSize(5)))
                .andExpect(jsonPath("$.data.merchantId").value(first.merchantId()))
                .andExpect(jsonPath("$.data.orderId").value(firstOrder))
                .andExpect(jsonPath("$.data.status").value("CREATED"))
                .andExpect(jsonPath("$.data.totalAmount").value(10.0))
                .andExpect(jsonPath("$.data.currency").value("KRW"));
        mvc.perform(get(orderPath(second, secondOrder)).header("Authorization", token))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
        for (long orderId : new long[] {secondOrder, legacyOrder, Long.MAX_VALUE}) {
            mvc.perform(get(orderPath(first, orderId)).header("Authorization", token))
                    .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("ORDER_NOT_FOUND"));
        }
        viewer.revoke();
        memberships.saveAndFlush(viewer);
        mvc.perform(get(target).header("Authorization", token))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    void oidcAllowsOnlyExactMerchantOrderGetAndSanitizesInvalidIdentifiers() throws Exception {
        StoreView store = store("FIRST");
        member(store, "actor-1", MembershipRole.OPERATOR);
        String token = "Bearer " + FIXTURE.token();
        String target = orderPath(store, tenantOrder(store));
        mvc.perform(get(target).header("Authorization", token)).andExpect(status().isOk());

        for (var method : java.util.List.of(org.springframework.http.HttpMethod.HEAD,
                org.springframework.http.HttpMethod.OPTIONS, org.springframework.http.HttpMethod.POST,
                org.springframework.http.HttpMethod.PUT, org.springframework.http.HttpMethod.PATCH,
                org.springframework.http.HttpMethod.DELETE)) {
            mvc.perform(request(method, target).header("Authorization", token)).andExpect(status().isForbidden());
        }
        for (String path : java.util.List.of("/api/orders/1", target + "/extra")) {
            mvc.perform(get(path).header("Authorization", token)).andExpect(status().isForbidden());
        }
        for (String path : java.util.List.of(orderPath(store, 0), orderPath(store, -1),
                "/api/merchants/invalid-merchant/orders/1",
                "/api/merchants/" + store.merchantId() + "/orders/invalid-order",
                "/api/merchants/" + store.merchantId() + "/orders/9223372036854775808")) {
            mvc.perform(get(path).header("Authorization", token))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("BAD_REQUEST"))
                    .andExpect(jsonPath("$.message").value("잘못된 요청입니다."))
                    .andExpect(jsonPath("$.data").isEmpty());
        }
    }

    @Test
    void merchantOrderCreationChecksWriteMembershipAndReplaysByRequestKey() throws Exception {
        StoreView first = store("FIRST");
        StoreView other = store("SECOND");
        var operator = member(first, "actor-1", MembershipRole.OPERATOR);
        member(first, "actor-2", MembershipRole.VIEWER);
        String path = "/api/merchants/" + first.merchantId() + "/orders";
        String token = "Bearer " + FIXTURE.token();
        String viewer = "Bearer " + FIXTURE.token(FIXTURE.claims().subject("actor-2").build(), FIXTURE.key, "at+jwt");
        String key = UUID.randomUUID().toString();
        String body = orderBody(first.id(), "10.00");

        mvc.perform(post(path).header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());
        for (String target : java.util.List.of(path, "/api/merchants/" + other.merchantId() + "/orders")) {
            mvc.perform(post(target).header("Authorization", target.equals(path) ? viewer : token)
                            .header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isForbidden());
        }
        mvc.perform(post(path).header("Authorization", token).header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON).content(orderBody(other.id(), "10.00")))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("STORE_NOT_FOUND"));

        mvc.perform(post(path).header("Authorization", token).header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("CREATED"))
                .andExpect(jsonPath("$.data.merchantId").value(first.merchantId()))
                .andExpect(jsonPath("$.data.customerId").doesNotExist());
        long orderId = java.util.Objects.requireNonNull(jdbc.queryForObject("select id from orders", Long.class));
        mvc.perform(post(path).header("Authorization", token).header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON).content(orderBody(first.id(), "10")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.orderId").value(orderId));
        mvc.perform(post(path).header("Authorization", token).header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON).content(orderBody(first.id(), "11.00")))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ORDER_CREATION_REQUEST_CONFLICT"));

        operator.revoke();
        memberships.saveAndFlush(operator);
        mvc.perform(post(path).header("Authorization", token).header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
        assertThat(jdbc.queryForObject("select count(*) from orders", Long.class)).isOne();
        assertThat(jdbc.queryForObject("select count(*) from outbox_events", Long.class)).isZero();
    }

    @Test
    void merchantOrderCreationRejectsMalformedInputWithoutEchoingIt() throws Exception {
        StoreView store = store("FIRST");
        member(store, "actor-1", MembershipRole.OPERATOR);
        String path = "/api/merchants/" + store.merchantId() + "/orders";
        String token = "Bearer " + FIXTURE.token();
        String key = UUID.randomUUID().toString();
        String body = orderBody(store.id(), "10.00");

        mvc.perform(post(path).header("Authorization", token).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("BAD_REQUEST"));
        mvc.perform(post(path).header("Authorization", token).header("Idempotency-Key", key, key)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest());
        mvc.perform(post(path).header("Authorization", token).header("Idempotency-Key", "1-1-1-1-1")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value("잘못된 요청입니다."));
        mvc.perform(post(path).header("Authorization", token).header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON).content("{malformed"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value("잘못된 요청입니다."));
        mvc.perform(post(path).header("Authorization", token).header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON).content(orderBody(store.id(), "10.001")))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value("잘못된 요청입니다."));
        assertThat(jdbc.queryForObject("select count(*) from orders", Long.class)).isZero();
    }

    @Test
    void merchantOrderCancellationRequiresWriteAndReplaysWithoutSideEffects() throws Exception {
        StoreView store = store("FIRST");
        var operator = member(store, "actor-1", MembershipRole.OPERATOR);
        member(store, "actor-2", MembershipRole.VIEWER);
        long orderId = tenantOrder(store);
        String target = orderPath(store, orderId) + "/cancel";
        String token = "Bearer " + FIXTURE.token();
        String viewer = "Bearer " + FIXTURE.token(FIXTURE.claims().subject("actor-2").build(), FIXTURE.key, "at+jwt");

        mvc.perform(post(target)).andExpect(status().isUnauthorized());
        mvc.perform(post(target).header("Authorization", viewer))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mvc.perform(get(target).header("Authorization", token)).andExpect(status().isForbidden());
        mvc.perform(post(target + "/extra").header("Authorization", token)).andExpect(status().isForbidden());
        assertThat(jdbc.queryForObject("select status from orders where id = ?", String.class, orderId))
                .isEqualTo("CREATED");

        mvc.perform(post(target).header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.orderId").value(orderId))
                .andExpect(jsonPath("$.data.status").value("CANCELLED"))
                .andExpect(jsonPath("$.data.customerId").doesNotExist());
        String updatedAt = jdbc.queryForObject("select cast(updated_at as varchar) from orders where id = ?",
                String.class, orderId);
        mvc.perform(post(target).header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("CANCELLED"));
        assertThat(jdbc.queryForObject("select cast(updated_at as varchar) from orders where id = ?",
                String.class, orderId)).isEqualTo(updatedAt);
        assertThat(jdbc.queryForObject("select count(*) from payments", Long.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from outbox_events", Long.class)).isZero();

        operator.revoke();
        memberships.saveAndFlush(operator);
        mvc.perform(post(target).header("Authorization", token))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    void merchantOrderCancellationHidesForeignAndLegacyOrdersAndRejectsPaymentInProgress() throws Exception {
        StoreView first = store("FIRST");
        StoreView other = store("SECOND");
        member(first, "actor-1", MembershipRole.OPERATOR);
        long current = tenantOrder(first);
        long foreign = tenantOrder(other);
        long legacy = java.util.Objects.requireNonNull(jdbc.queryForObject("""
                insert into orders (customer_id, total_amount, currency, status, created_at, updated_at)
                values ('legacy-fixture', 10, 'KRW', 'CREATED', current_timestamp, current_timestamp)
                returning id
                """, Long.class));
        jdbc.update("update orders set status = 'PAYMENT_PENDING' where id = ?", current);
        String token = "Bearer " + FIXTURE.token();

        mvc.perform(post(orderPath(other, foreign) + "/cancel").header("Authorization", token)
                        .header("X-Merchant-Id", first.merchantId())
                        .param("merchantId", first.merchantId().toString()))
                .andExpect(status().isForbidden());
        for (long id : new long[] {foreign, legacy, Long.MAX_VALUE}) {
            mvc.perform(post(orderPath(first, id) + "/cancel").header("Authorization", token))
                    .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("ORDER_NOT_FOUND"));
        }
        mvc.perform(post(orderPath(first, current) + "/cancel").header("Authorization", token))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_ORDER_STATE"));
        for (String id : java.util.List.of("0", "-1", "invalid-order", "9223372036854775808")) {
            mvc.perform(post("/api/merchants/" + first.merchantId() + "/orders/" + id + "/cancel")
                            .header("Authorization", token))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("BAD_REQUEST"))
                    .andExpect(jsonPath("$.message").value("잘못된 요청입니다."));
        }
        assertThat(jdbc.queryForList("select status from orders order by id", String.class))
                .containsExactly("PAYMENT_PENDING", "CREATED", "CREATED");
    }

    private String orderBody(long storeId, String amount) {
        return """
                {"storeId":%d,"customerId":"fixture","totalAmount":%s,"currency":"KRW"}
                """.formatted(storeId, amount);
    }

    @Test
    void notificationManualReviewHttpUsesReadMembershipAndReturnsOnlySafeScopedRows() throws Exception {
        StoreView first = store("FIRST");
        StoreView other = store("SECOND");
        var viewer = member(first, "actor-1", MembershipRole.VIEWER);
        long orderId = tenantOrder(first);
        long notificationId = notificationIntent(first, orderId, "MANUAL_INTERVENTION_REQUIRED", "hidden error detail");
        notificationIntent(first, orderId, "RETRY_SCHEDULED", "DELIVERY_REJECTED");
        notificationIntent(other, tenantOrder(other), "MANUAL_INTERVENTION_REQUIRED", "DELIVERY_LEASE_EXPIRED");
        String prefix = "/api/merchants/";
        String suffix = "/settlement-notifications/manual-review";
        String target = prefix + first.merchantId() + suffix;
        String token = "Bearer " + FIXTURE.token();

        mvc.perform(get(target)).andExpect(status().isUnauthorized());
        mvc.perform(get(target).header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
                .andExpect(jsonPath("$.data.entries.length()").value(1))
                .andExpect(jsonPath("$.data.entries[0].notificationId").value(notificationId))
                .andExpect(jsonPath("$.data.entries[0].orderId").value(orderId))
                .andExpect(jsonPath("$.data.entries[0].failureCode").value("DELIVERY_UNCLASSIFIED"))
                .andExpect(jsonPath("$.data.entries[0].createdAt").exists())
                .andExpect(jsonPath("$.data.entries[0].lastAttemptAt").exists())
                .andExpect(jsonPath("$.data.entries[0].updatedAt").exists())
                .andExpect(jsonPath("$.data.entries[0].payload").doesNotExist())
                .andExpect(jsonPath("$.data.entries[0].failureReason").doesNotExist())
                .andExpect(jsonPath("$.data.entries[0].recipientRef").doesNotExist())
                .andExpect(jsonPath("$.data.nextAfterNotificationId").isEmpty());
        mvc.perform(get(target).header("Authorization", token)
                        .param("afterNotificationId", Long.toString(notificationId)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.entries.length()").value(0));
        mvc.perform(get(prefix + other.merchantId() + suffix).header("Authorization", token)
                        .param("merchantId", first.merchantId().toString()))
                .andExpect(status().isForbidden());
        mvc.perform(post(target).header("Authorization", token)).andExpect(status().isForbidden());
        mvc.perform(get(target + "/extra").header("Authorization", token)).andExpect(status().isForbidden());
        for (String cursor : java.util.List.of("-1", "invalid", "9223372036854775808")) {
            mvc.perform(get(target).header("Authorization", token).param("afterNotificationId", cursor))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("BAD_REQUEST"))
                    .andExpect(jsonPath("$.message").value("잘못된 요청입니다."));
        }
        viewer.revoke();
        memberships.saveAndFlush(viewer);
        mvc.perform(get(target).header("Authorization", token)).andExpect(status().isForbidden());
        assertThat(jdbc.queryForObject("select status from notification_events where id = ?", String.class, notificationId))
                .isEqualTo("MANUAL_INTERVENTION_REQUIRED");
    }

    @Test
    void oidcInviteeCanAcceptWithoutMembershipAndOnlyReceivesTheIssuedRole() throws Exception {
        StoreView store = store("FIRST");
        var issuer = member(store, "issuer", MembershipRole.OPERATOR);
        String jwt = FIXTURE.token(FIXTURE.claims().claim("roles", java.util.List.of("OPERATOR", "ROLE_ADMIN"))
                .build(), FIXTURE.key, "at+jwt");
        String recipient = TrustedActorResolver.actorId(FIXTURE.issuer(), "actor-1");
        var invitation = invitations.issue(store.merchantId(), issuer.getActorId(), recipient,
                MerchantMembershipInvitations.Role.VIEWER).orElseThrow();
        String body = "{\"token\":\"" + invitation.token() + "\"}";

        mvc.perform(get(path(store)).header("Authorization", "Bearer " + jwt))
                .andExpect(status().isForbidden());
        mvc.perform(post(INVITATION_PATH, store.merchantId()).header("Authorization", "Bearer " + jwt)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isNoContent()).andExpect(content().string(""))
                .andExpect(header().string("Cache-Control", "no-store"));
        mvc.perform(get(path(store)).header("Authorization", "Bearer " + jwt))
                .andExpect(status().isOk());
        assertThat(memberships.findByMerchantIdAndActorIdAndActiveTrue(store.merchantId(), recipient)
                .orElseThrow().getRole()).isEqualTo(MembershipRole.VIEWER);

        var replay = mvc.perform(post(INVITATION_PATH, store.merchantId()).header("Authorization", "Bearer " + jwt)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"))
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
                .andReturn().getResponse().getContentAsString();
        assertThat(replay).doesNotContain(invitation.token(), jwt, recipient);
    }

    @Test
    void invitationRequestRejectsUntrustedActorsForeignTenantsAndRevokedIssuer() throws Exception {
        StoreView first = store("FIRST");
        StoreView second = store("SECOND");
        var issuer = member(first, "issuer", MembershipRole.OPERATOR);
        String recipient = TrustedActorResolver.actorId(FIXTURE.issuer(), "actor-1");
        var invitation = invitations.issue(first.merchantId(), issuer.getActorId(), recipient,
                MerchantMembershipInvitations.Role.VIEWER).orElseThrow();
        String body = "{\"token\":\"" + invitation.token() + "\"}";
        String validJwt = FIXTURE.token();
        String outsiderJwt = FIXTURE.token(
                FIXTURE.claims().subject("outsider").claim("actorId", recipient).claim("role", "OPERATOR").build(),
                FIXTURE.key, "at+jwt");

        var wrongActor = mvc.perform(post(INVITATION_PATH, first.merchantId())
                        .header("Authorization", "Bearer " + outsiderJwt).header("X-Actor-Id", recipient)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"))
                .andReturn().getResponse().getContentAsString();
        var wrongMerchant = mvc.perform(post(INVITATION_PATH, second.merchantId())
                        .header("Authorization", "Bearer " + validJwt)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden()).andReturn().getResponse().getContentAsString();
        assertThat(wrongMerchant).isEqualTo(wrongActor).doesNotContain(invitation.token(), recipient);

        issuer.revoke();
        memberships.saveAndFlush(issuer);
        var revokedIssuer = mvc.perform(post(INVITATION_PATH, first.merchantId())
                        .header("Authorization", "Bearer " + validJwt)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden()).andReturn().getResponse().getContentAsString();
        assertThat(revokedIssuer).isEqualTo(wrongActor);
    }

    @Test
    void invitationRouteRequiresOidcPostAndFixedBadRequestResponses() throws Exception {
        String body = "{\"token\":\"fake\"}";
        mvc.perform(post(INVITATION_PATH, 1).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")));
        for (String invalid : java.util.List.of(FIXTURE.token(FIXTURE.claims().build(), FIXTURE.key, "JWT"),
                FIXTURE.token(FIXTURE.claims().audience("other-api").build(), FIXTURE.key, "at+jwt"))) {
            mvc.perform(post(INVITATION_PATH, 1).header("Authorization", "Bearer " + invalid)
                            .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isUnauthorized());
        }

        String authorization = "Bearer " + FIXTURE.token();
        mvc.perform(get(INVITATION_PATH, 1).header("Authorization", authorization))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/merchants/1/membership-invitations").header("Authorization", authorization)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());

        var malformed = mvc.perform(post(INVITATION_PATH, 1).header("Authorization", authorization)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"excluded-input\",\"role\":\"OPERATOR\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("BAD_REQUEST"))
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
                .andReturn().getResponse().getContentAsString();
        assertThat(malformed).doesNotContain("excluded-input", "OPERATOR");
        mvc.perform(post(INVITATION_PATH, "invalid-id").header("Authorization", authorization)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("BAD_REQUEST"));
    }

    private long notificationIntent(StoreView store, long orderId, String status, String failureCode) {
        return java.util.Objects.requireNonNull(jdbc.queryForObject("""
                with source as (
                    insert into settlements (merchant_id, order_id, ownership_mode, status, created_at, updated_at)
                    values (?, ?, 'TENANT', 'REQUESTED', current_timestamp, current_timestamp)
                    returning id, merchant_id, order_id
                )
                insert into notification_events (merchant_id, order_id, source_settlement_id, ownership_mode,
                    event_type, template_key, status, failure_code, payload, failure_reason,
                    created_at, last_attempt_at, updated_at)
                select merchant_id, order_id, id, 'TENANT', 'SETTLEMENT_REQUESTED', 'tenant.settlement-requested.v1',
                    ?, ?, 'fixture payload', 'fixture reason', current_timestamp, current_timestamp, current_timestamp
                from source
                returning id
                """, Long.class, store.merchantId(), orderId, status, failureCode));
    }

    private long tenantOrder(StoreView store) {
        return orders.create(store.merchantId(), new CreateTenantOrderCommand(
                store.id(), "fixture", BigDecimal.TEN, "KRW")).orderId();
    }

    private String orderPath(StoreView store, long orderId) {
        return "/api/merchants/" + store.merchantId() + "/orders/" + orderId;
    }

    private long deadLetter(StoreView store) {
        long order = tenantOrder(store);
        return java.util.Objects.requireNonNull(jdbc.queryForObject("""
                insert into outbox_events (
                    ownership_mode, merchant_id, order_id, topic, event_type, payload, status,
                    version, failure_code, created_at, updated_at
                ) values ('TENANT', ?, ?, ?, 'TENANT_SETTLEMENT_REQUESTED', '{}', 'DEAD_LETTER',
                    3, 'Timeout', current_timestamp, current_timestamp)
                returning id
                """, Long.class, store.merchantId(), order, TenantSettlementEvent.TOPIC));
    }

    private StoreView store(String code) {
        Long merchantId = merchants.registerMerchant(new MerchantRegistrationCommand(code, code, "Asia/Seoul")).id();
        return merchants.registerStore(new StoreRegistrationCommand(merchantId, "STORE", code + " store"));
    }

    private MerchantMembership member(StoreView store, String subject, MembershipRole role) {
        return memberships.saveAndFlush(new MerchantMembership(store.merchantId(),
                TrustedActorResolver.actorId(FIXTURE.issuer(), subject), role));
    }

    private String path(StoreView store) {
        return "/api/merchants/" + store.merchantId() + "/stores/" + store.id();
    }
}
