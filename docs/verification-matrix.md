# Verification Matrix

이 문서는 README/docs의 구현 주장과 실제 코드/테스트 위치를 대조하기 위한 문서입니다.
긴 Markdown table 대신 capability별 block으로 유지해 raw diff에서 검토하기 쉽게 정리합니다.

구현 기준은 [Project Status](project-status.md), 승인 적용 단계의 과거 수치는
[HB3c-4 검증 보고서](verification/tenant-payment-approval-test-report.md)를 참고합니다.

### Tenant stock shortage threshold and history

- Implementation: V27, `TenantStockShortages`, `TenantStockShortageService`, reservation movement hook.
- Tests: `TenantStockShortageIntegrationTest` — crossing boundary/zero/max/unconfigured, replay,
  recovery and re-crossing, concurrent reservations/configuration, multi-SKU/caller/history-write rollback,
  merchant isolation/scoped FK, append-only/cursor, V26→V27 preservation.
- Boundary: internal authorized-caller contract only; no HTTP, Kafka/Outbox publication or channel delivery.
- Contract: [V27 내부 부족 감지](productization/tenant-stock-shortage.md).

### Tenant Settlement Request and Relay Recovery

- Implementation: V11/V12, `TenantSettlementRelay`, `TenantSettlementDeliveryStore`, `TenantSettlementListener`.
- Tests: `TenantPaymentApprovalIntegrationTest`와 `TenantSettlementLeaseIntegrationTest`. 승인·outbox 롤백, Kafka 처리, 정산 행 멱등성, lease 만료 및 fencing, 재시도와 dead-letter를 다룹니다.
- Reproduce: [제품화 P0 데모](flows/tenant-settlement-request.md). 테스트 결과는 해당 커밋의 CI 또는 실행 XML을 기준으로 확인합니다.

### HB3c-4 tenant approval application

- Tests: `TenantPaymentApprovalIntegrationTest`, `TenantPaymentPreparationIntegrationTest`.
- Boundary: verifier unavailable fail-closed, owner/payment/amount/currency match, transactional CAS and audit rollback.
- Approval evidence comes from a test-only verifier. See the tenant settlement entry above for downstream coverage.

### HB3c-3 tenant downstream status

- Tests: `TenantDownstreamStatusQueryTest`, `TenantDownstreamStatusIntegrationTest`.
- Boundary: parent owner checked first, scoped latest status only, legacy isolation in both directions, READY with no downstream writes.
- Read-slice tests cover status lookup. See the tenant settlement entry above for downstream writes.

### HB3c-2 tenant preparation trace

- Tests: `TenantPaymentPreparationTest`, `TenantPaymentPreparationIntegrationTest`.
- Boundary: same-owner audit/step, V9 FK, legacy isolation, rollback at each write, duplicate/cancellation race.
- Audit and step record only committed internal preparation success; not PG approval or a failure history.

### HB3c-1 internal tenant payment preparation

- Tests: `TenantPaymentPreparationTest`, `TenantPaymentPreparationIntegrationTest`.
- Boundary: owner/scope/state claim, same-transaction READY, rollback, race, parent FK, legacy isolation.
- Docs: [설계와 달성률](productization/tenant-payment-preparation.md).
- No PG dispatch, provider idempotency, HTTP, or recovery.

### HB3b internal tenant order commands

- Tests: `TenantOrderCommandServiceTest`, `TenantOrderCommandIntegrationTest`.
- Boundary: owner/store 조건, 생성 snapshot, 상태 조건부 취소, V9 업그레이드 보존. HTTP와 결제/환불은 미구현.
- Docs: [설계 및 사후 검토](productization/tenant-order-write-boundary.md).

### HB3a internal tenant order header read

- Status: Verified (unit/PostgreSQL fixtures; internal read port only)
- Implementation: `TenantOrderQuery`, `TenantOrderQueryService`, `TenantOrderReadRepository` scalar projection.
- Tests: `TenantOrderQueryServiceTest`, `TenantOrderQueryIntegrationTest`.
- Boundary: 양수 owner/order 필수, foreign/legacy/missing 동일 not-found, 고객 식별자/설명 제외.
  내부 호출자의 인증/membership 사전 검사가 필요하며 HTTP writer/tenant workflow 구현이 아님.
- Docs: `docs/productization/tenant-order-read-boundary.md`.

### HB2 ownership expand and legacy isolation

- Status: Verified (PostgreSQL fixtures/isolated V8 upgrade; production migration 미실행)
- Implementation: V9, `LegacyCommerceEntity`, 7개 `SQLRestriction`, outbox/notification bulk claim guards.
- Tests: `CommerceOwnershipMigrationIntegrationTest`, 기존 전체 회귀.
- Boundary: HB2 범위는 V8 데이터/legacy orphan 보존, TENANT DB 제약과 기존 runtime 차단. 후속 writer는 HB3b 참조.

Status 값은 다음 의미로 사용합니다.

- `Verified`: 구현이 있고 현재 테스트 커버리지로 확인합니다.
- `Implemented`: 구현은 있으나 이 문서에서 별도 end-to-end 검증으로 주장하지 않습니다.
- `Future Scope`: 후속 구현 또는 문서화 대상으로 남긴 범위입니다.
- `Mismatch Fixed`: 문서 감사에서 기존 문구와 실제 구현 차이를 정리한 항목입니다.
- `Not Implemented`: 현재 코드에 구현되어 있지 않습니다.

## Order / Auth APIs

기존 주문/전역 admin/token APIs의 검증은 명시적인 demo mode 기준입니다.
disabled/oidc mode는 이 legacy 경로를 차단합니다.

### OIDC Resource Server foundation

- Status: Verified (local signed JWT/JWKS fixture; production provider 미연결)
- Implementation: `SecurityConfig`, `OidcSecurityConfig`, `StrictClaimShapeJwtDecoder`, `TrustedActorResolver`
- Tests: `OidcJwtDecoderTest`, `OidcPropertiesTest`, `SecurityModeTest`, `OidcApplicationIntegrationTest`
- Docs: `docs/productization/oidc-resource-server.md`
- Notes: token 검증과 demo/legacy 차단. 후속 store GET은 active READ membership 확인 후 허용하며 실제 IdP는 미연결.

### Merchant-scoped store HTTP read

- Status: Verified (local signed JWT/JWKS + PostgreSQL/Kafka fixture)
- Implementation: `MerchantStoreController`, `MerchantRequestAccessAdapter`, `MerchantAccessApplication`, `MerchantApplication`
- Tests: `MerchantRequestAccessAdapterTest`, `MerchantStoreControllerTest`, `OidcApplicationIntegrationTest`, `SecurityModeTest`
- Docs: `docs/productization/merchant-tenant-http-access.md`, `docs/openapi/openapi.yaml`
- Notes: OIDC-only GET 한 개. actor spoof/tenant isolation/revoke/정지/400/401/403/404 및 타 method 차단. provisioning/legacy ownership 미완료.

### Order create API

- Status: Verified
- Implementation: `OrderController#createOrder`, `OrderFacadeService`, `OrderService`
- Tests: `OrderFlowIntegrationTest#createOrder_and_flow_endpoint_work_withJwt`
- Docs: `README.md`, `docs/flows/README.md`
- Notes: `POST /api/orders`는 JWT 인증이 필요합니다.

### Order detail API

- Status: Verified
- Implementation: `OrderController#getOrder`, `OrderFacadeService#getOrderDetail`
- Tests: `OrderFlowIntegrationTest#createOrder_and_flow_endpoint_work_withJwt`
- Tests: `AdminReprocessingIntegrationTest`
- Docs: `README.md`, `docs/flows/README.md`
- Notes: `GET /api/orders/{orderId}` 응답은 payment/settlement/notification 상태 요약을 포함합니다.

### Order orchestration flow

- Status: Verified
- Implementation: `OrderController#orchestrate`, [CommerceOrchestrationService](/src/main/java/io/github/gseobi/commerce/orchestration/orchestration/service/CommerceOrchestrationService.java)
- Tests: [OrderFlowIntegrationTest#orchestrate_happyPath_and_duplicateCall_isIdempotent](/src/test/java/io/github/gseobi/commerce/orchestration/order/controller/OrderFlowIntegrationTest.java)
- Tests: `OrderOutboxHappyPathIntegrationTest`
- Docs: `README.md`, `docs/architecture/README.md`, `docs/flows/README.md`
- Notes: `POST /api/orders/{orderId}/orchestrate`가 payment, settlement, notification, outbox append를 조율합니다.

### Demo JWT token issuance

- Status: Verified
- Implementation: `AuthController#issueToken`, `JwtTokenProvider`
- Tests: `OrderFlowIntegrationTest`, `AdminReprocessingIntegrationTest`
- Tests: `NotificationRetryProcessorIntegrationTest` token setup
- Docs: `README.md`, `docs/troubleshooting.md`
- Notes: explicit demo mode와 local/test profile 전용. refresh token/user store는 없습니다.

## Payment / Settlement

### Payment approval idempotency

- Status: Verified
- Implementation: [PaymentService#approve](/src/main/java/io/github/gseobi/commerce/orchestration/payment/service/PaymentService.java), `PaymentRepository#findByPaymentRequestId`
- Tests: [PaymentServiceTest#approve_idempotent_replay_reuses_existing_payment_without_provider_call](/src/test/java/io/github/gseobi/commerce/orchestration/payment/service/PaymentServiceTest.java)
- Tests: [PaymentServiceTest#approve_idempotent_replay_reusesConfirmationRequiredPayment_without_provider_call](/src/test/java/io/github/gseobi/commerce/orchestration/payment/service/PaymentServiceTest.java)
- Docs: `README.md`, `docs/architecture/README.md`, `docs/design-notes.md`
- Notes: 같은 `paymentRequestId` replay는 provider approve를 다시 호출하지 않습니다.

### Mock provider timeout/unknown state handling

- Status: Verified
- Implementation: `MockPaymentProviderClient`, [PaymentService#approve](/src/main/java/io/github/gseobi/commerce/orchestration/payment/service/PaymentService.java)
- Implementation: `PaymentStatus.CONFIRMATION_REQUIRED`
- Tests: `MockPaymentProviderClientTest#approve_timeoutUnknownToken_returnsConfirmationRequired`
- Tests: [PaymentServiceTest#approve_timeoutUnknown_savesConfirmationRequired_andDoesNotTreatAsSuccess](/src/test/java/io/github/gseobi/commerce/orchestration/payment/service/PaymentServiceTest.java)
- Tests: [OrderFlowIntegrationTest#orchestrate_paymentTimeoutUnknown_recordsConfirmationRequiredPayment](/src/test/java/io/github/gseobi/commerce/orchestration/order/controller/OrderFlowIntegrationTest.java)
- Docs: `README.md`, `docs/flows/payment-timeout-confirmation-flow.md`, `docs/test-report.md`
- Notes: `PAYMENT_TIMEOUT_UNKNOWN` description token은 실제 PG 연동이 아닌 mock/dummy scenario입니다.
- Notes: payment는 `CONFIRMATION_REQUIRED`로 남기지만 order는 성공 처리하지 않고 payment failure branch로 통제합니다.
- Notes: external provider confirmation request, admin confirmation API, OpenAPI path는 구현하지 않았습니다.

### Settlement failure compensation

- Status: Verified
- Implementation: [CommerceOrchestrationService#handleSettlementFailure](/src/main/java/io/github/gseobi/commerce/orchestration/orchestration/service/CommerceOrchestrationService.java)
- Implementation: [PaymentService#cancelLatestApprovedPayment](/src/main/java/io/github/gseobi/commerce/orchestration/payment/service/PaymentService.java)
- Tests: [OrderFlowIntegrationTest#orchestrate_settlementFailure_recordsCompensation](/src/test/java/io/github/gseobi/commerce/orchestration/order/controller/OrderFlowIntegrationTest.java)
- Docs: `README.md`, `docs/flows/README.md`, `docs/design-notes.md`
- Notes: settlement 실패 시 payment cancel compensation 후 주문을 `CANCELLED`로 닫습니다.

## Notification / Recovery

### Notification failure policy

- Status: Verified
- Implementation: `NotificationService`, `CommerceOrchestrationService#handleNotificationFailure`
- Tests: `OrderFlowIntegrationTest`, `NotificationRecoveryIntegrationTest`
- Docs: `README.md`, `docs/flows/README.md`, `docs/design-notes.md`
- Notes: `AUTO_RETRY`, `MANUAL_INTERVENTION`, `IGNORE` 분기를 구분합니다.

### Notification retry due processor

- Status: Verified
- Implementation: [NotificationRetryProcessor#processDueRetryEvents](/src/main/java/io/github/gseobi/commerce/orchestration/orchestration/service/NotificationRetryProcessor.java)
- Implementation: `NotificationRetryOperations`
- Tests: `NotificationRetryProcessorTest`, [NotificationRetryProcessorIntegrationTest](/src/test/java/io/github/gseobi/commerce/orchestration/integration/NotificationRetryProcessorIntegrationTest.java)
- Docs: `README.md`, `docs/design-notes.md`, `docs/troubleshooting.md`
- Notes: due `RETRY_SCHEDULED` event만 claim 후 처리합니다.

### Admin API security

- Status: Verified
- Implementation: `SecurityConfig` `/api/admin/**.hasRole("ADMIN")`
- Tests: `AdminReprocessingIntegrationTest#adminRetryOutboxDeadLetter_requiresAdminRole_andRepublishesEvent`
- Tests: `AdminNotificationRetryControllerTest`
- Docs: `README.md`, `docs/runbooks/admin-recovery-runbook.md`
- Notes: 일반 USER의 admin outbox retry 접근은 `403`으로 검증됩니다.

### Admin notification retry

- Status: Verified
- Implementation: `AdminController#retryNotification`, [AdminReprocessingService#retryNotification](/src/main/java/io/github/gseobi/commerce/orchestration/admin/service/AdminReprocessingService.java)
- Implementation: `AdminRecoveryContext`
- Tests: [AdminReprocessingIntegrationTest#adminRetryNotification_completesFailedOrder](/src/test/java/io/github/gseobi/commerce/orchestration/admin/controller/AdminReprocessingIntegrationTest.java)
- Tests: `NotificationRecoveryIntegrationTest`, `AdminReprocessingServiceTest`
- Docs: `README.md`, `docs/runbooks/admin-recovery-runbook.md`
- Notes: 실패 notification 단위만 `SENT`로 복구하고 order를 `COMPLETED`로 복구합니다.
- Notes: Optional `operatorId`/`reason`은 audit detail에 기록됩니다.

### Admin notification ignore

- Status: Verified
- Implementation: `AdminController#ignoreNotification`, `AdminReprocessingService#ignoreNotification`
- Implementation: `AdminRecoveryContext`
- Tests: `NotificationRecoveryIntegrationTest#notificationManualPolicy_requiresManualInterventionAndAllowsAdminIgnore`
- Tests: `AdminReprocessingServiceTest`
- Docs: `README.md`, `docs/runbooks/admin-recovery-runbook.md`
- Notes: manual intervention 대상 notification을 `IGNORED`로 정리합니다.
- Notes: No-body 호출은 계속 지원됩니다.

### Admin notification retry-due HTTP trigger

- Status: Verified
- Implementation: `AdminNotificationRetryController#retryDueNotificationEvents`
- Implementation: `NotificationRetrySchedulerTrigger`
- Tests: `AdminNotificationRetryControllerTest`
- Tests: `NotificationRetryProcessorIntegrationTest#retryDueNotificationEvents_returnsBatchResultSummary`
- Docs: `README.md`, `docs/design-notes.md`, `docs/runbooks/admin-recovery-runbook.md`
- Docs: `docs/test-report.md`
- Notes: `POST /api/admin/notification-events/retry-due`는 `ApiResponse` envelope 없이 batch result를 직접 반환합니다.

### Admin outbox dead-letter retry

- Status: Verified
- Implementation: `AdminController#retryOutboxDeadLetter`
- Implementation: [AdminReprocessingService#retryOutboxDeadLetter](/src/main/java/io/github/gseobi/commerce/orchestration/admin/service/AdminReprocessingService.java)
- Implementation: `OutboxAdminApplication`, `AdminRecoveryContext`
- Tests: [AdminReprocessingIntegrationTest](/src/test/java/io/github/gseobi/commerce/orchestration/admin/controller/AdminReprocessingIntegrationTest.java), [OutboxRetryDeadLetterIntegrationTest](/src/test/java/io/github/gseobi/commerce/orchestration/integration/OutboxRetryDeadLetterIntegrationTest.java)
- Tests: `AdminReprocessingServiceTest`
- Docs: `README.md`, `docs/runbooks/admin-recovery-runbook.md`, `docs/sql/outbox-operations.sql`
- Notes: `DEAD_LETTER` outbox event만 admin retry 대상입니다.
- Notes: Optional `operatorId`/`reason`은 audit detail에 기록됩니다.

## Outbox / Reliability

### Outbox publish adapter

- Status: Verified
- Implementation: `OutboxEventPublisher`, [KafkaOutboxEventPublisher](/src/main/java/io/github/gseobi/commerce/orchestration/infrastructure/kafka/KafkaOutboxEventPublisher.java), [OutboxPublisherService](/src/main/java/io/github/gseobi/commerce/orchestration/outbox/service/OutboxPublisherService.java)
- Tests: [OutboxPublisherServiceTest](/src/test/java/io/github/gseobi/commerce/orchestration/outbox/service/OutboxPublisherServiceTest.java), `OrderOutboxHappyPathIntegrationTest`
- Docs: `README.md`, `docs/architecture/README.md`, `docs/flows/README.md`
- Notes: 상태 전이는 service가, Kafka send는 infrastructure adapter가 담당합니다.
- Notes: typed `OrderEventType` intent와 JSON 직렬화는 outbox 소유. adapter는 entity 대신 immutable `OutboxPublishMessage`만 받습니다.
- Tests: `OutboxServiceTest`, `KafkaOutboxEventPublisherTest`, 기존 unit/Kafka integration/Modulith 회귀.

### Outbox processing claim

- Status: Verified
- Implementation: `OutboxEventRepository#claimPublishableEvent`
- Implementation: [OutboxPublisherService#publishReadyEvents](/src/main/java/io/github/gseobi/commerce/orchestration/outbox/service/OutboxPublisherService.java)
- Tests: [OutboxPublisherServiceTest#publishReadyEvents_skipsAlreadyProcessingEventWhenClaimFails](/src/test/java/io/github/gseobi/commerce/orchestration/outbox/service/OutboxPublisherServiceTest.java)
- Docs: `README.md`, `docs/architecture/README.md`, `docs/flows/README.md`
- Notes: `READY` / `RETRY_WAIT` event를 `PROCESSING`으로 선점한 실행자만 publish합니다.

## Observability

### Metrics and structured logging

- Status: Verified
- Implementation: [CommerceRecoveryMetrics](/src/main/java/io/github/gseobi/commerce/orchestration/common/metrics/CommerceRecoveryMetrics.java), [OutboxPublisherService](/src/main/java/io/github/gseobi/commerce/orchestration/outbox/service/OutboxPublisherService.java)
- Implementation: [NotificationRetryProcessor](/src/main/java/io/github/gseobi/commerce/orchestration/orchestration/service/NotificationRetryProcessor.java), [AdminReprocessingService](/src/main/java/io/github/gseobi/commerce/orchestration/admin/service/AdminReprocessingService.java)
- Tests: [CommerceRecoveryMetricsTest](/src/test/java/io/github/gseobi/commerce/orchestration/common/metrics/CommerceRecoveryMetricsTest.java), [OutboxPublisherServiceTest](/src/test/java/io/github/gseobi/commerce/orchestration/outbox/service/OutboxPublisherServiceTest.java)
- Tests: `NotificationRetryProcessorTest`, `AdminReprocessingServiceTest`
- Docs: `README.md`, `docs/architecture/README.md`
- Docs: `docs/runbooks/admin-recovery-runbook.md`
- Docs: `docs/operations/observability-alert-candidates.md`
- Notes: Custom metric과 structured log event만 구현되어 있으며 dashboard/alert rule은 없습니다.

### Observability alert candidates

- Status: Future Scope
- Implementation: 없음
- Tests: 없음
- Docs: `docs/operations/observability-alert-candidates.md`
- Notes: 현재 metric/log/audit 신호를 기준으로 alert 후보를 문서화했습니다.
- Notes: alert rule configuration은 구현하지 않았습니다.

## Architecture / Platform

### Merchant/store foundation core

- Status: Verified
- Implementation: `merchant` module, `MerchantApplication`, `Merchant`, `Store`
- Implementation: `V7__merchant_foundation.sql`
- Tests: `MerchantTest`, `MerchantServiceTest`, `MerchantFoundationIntegrationTest`
- Tests: `ModulithArchitectureTest#verifiesModularStructure`
- Docs: `docs/productization/README.md`
- Docs: `docs/verification/merchant-foundation-core-test-report.md`
- Notes: 등록/목록은 내부 계약만 제공. 후속 OIDC-only store GET 한 개를 READ 권한 확인 후 노출.
- Notes: store 단건/목록 조회는 merchant-scoped repository query를 사용합니다.
- Notes: V9 legacy guard와 HB3b 내부 주문 writer를 구현했습니다. SaaS 거래 API/worker와 실제 IdP 운영 연결은 미완료입니다.

### Merchant membership access

- Status: Verified (internal contract only)
- Implementation: `MerchantAccessService`, `MerchantMembership`, `V8__merchant_membership.sql`
- Tests: `MerchantAccessServiceTest`, `MerchantMembershipIntegrationTest`
- Docs: `docs/productization/merchant-membership-access.md`
- Docs: `docs/verification/merchant-membership-access-test-report.md`
- Notes: 활성 membership과 사업자 상태를 DB에서 확인하고 READ/WRITE를 제한합니다.
- Notes: store GET의 HTTP 인증 연결만 완료. membership 관리 API, 기존 business aggregate 보호는 Future Scope입니다.

### Spring Modulith boundary verification

- Status: Verified
- Implementation: `package-info.java` module rules, `*.api` named interfaces
- Tests: [ModulithArchitectureTest#verifiesModularStructure](/src/test/java/io/github/gseobi/commerce/orchestration/architecture/ModulithArchitectureTest.java)
- Docs: `README.md`, `docs/architecture/README.md`, `docs/implementation-review-notes.md`
- Notes: `ApplicationModules.verify()`로 module boundary를 검증합니다.

### Docker Compose local environment

- Status: Implemented
- Implementation: `compose.yaml`, `.env.example`, `application-local.yaml`
- Tests: CI workflow의 Docker availability check, local `docker compose up -d` 문서화
- Docs: `README.md`, `docs/troubleshooting.md`
- Notes: PostgreSQL, Kafka, Kafka UI 로컬 실행 구성을 제공합니다.

### CI test workflow

- Status: Implemented
- Implementation: `.github/workflows/ci.yml`
- Tests: GitHub Actions `build-and-test`, `integration-test` jobs
- Docs: `README.md`, `docs/test-report.md`
- Notes: workflow는 compile/test/integrationTest와 report upload를 유지합니다.
- Notes: 현재 원격 실행 결과 자체는 이 표에서 주장하지 않습니다.

### OpenAPI / ApiDog readiness

- Status: Verified
- Implementation: `docs/openapi/openapi.yaml`, `docs/openapi/README.md`
- Tests: YAML syntax parse, ApiDog manual import, `git diff --check`, Gradle verification
- Docs: `README.md`, `docs/README.md`, `docs/openapi/README.md`
- Docs: `docs/verification/claim-audit.md`
- Notes: 구현된 endpoint만 static OpenAPI 3.0.3 spec에 포함합니다.
- Notes: ApiDog import는 개발자가 로컬에서 수동 확인했으며, 자동 검증으로 과장하지 않습니다.
- Notes: Future scope API는 paths에 넣지 않습니다.

### AI-assisted verification workflow

- Status: Implemented
- Implementation: `AGENTS.md`, `docs/ai-assisted-development.md`
- Implementation: `docs/verification/claim-audit.md`
- Tests: claim audit inspection, controller/OpenAPI comparison, Gradle verification
- Docs: `README.md`, `docs/README.md`, `docs/test-report.md`
- Notes: AI Agent는 생산성 도구로 사용하고, 구현 범위와 검증 책임은 개발자 주도 기준으로 문서화합니다.

### Productization delivery harness

- Status: Implemented
- Implementation: `AGENTS.md`, `.github/pull_request_template.md`
- Implementation: `docs/productization/README.md`, `docs/productization/module-delivery-playbook.md`
- Tests: documentation link inspection, `git diff --check`, Gradle verification
- Docs: `docs/README.md`, `docs/agent-guides/workflow.md`
- Notes: 기능별 branch/PR/verification/report 절차와 제품화 단계별 exit criteria를 정의합니다.
- Notes: P0는 부분 구현/In Progress, P1~P6는 Planned이며 production 운영 완료를 주장하지 않습니다.

## Future Scope / Not Implemented

이 섹션의 항목은 README, Technical Decisions, Technical Discussion Points에서 구현된 기능처럼 말하지 않습니다. OpenAPI path에도 Future Scope API를 추가하지 않습니다.

### Provider callback flow

- Status: Future Scope
- Implementation: 없음
- Tests: 없음
- Docs: `docs/flows/provider-callback-flow-review.md`, `README.md`
- Docs: `docs/architecture/README.md`, `docs/design-notes.md`, `docs/troubleshooting.md`
- Notes: Design review document를 추가했습니다.
- Notes: production code에는 구현하지 않았고 OpenAPI paths에도 포함하지 않았습니다.
- Notes: Timeout confirmation model 확정 이후 후속 구현 후보로 유지합니다.

### WebClient timeout confirmation flow

- Status: Partial
- Implementation: `MockPaymentProviderClient`, `PaymentStatus.CONFIRMATION_REQUIRED`
- Tests: `MockPaymentProviderClientTest`, `PaymentServiceTest`, `OrderFlowIntegrationTest`
- Docs: `docs/flows/payment-timeout-confirmation-flow.md`, `docs/design-notes.md`, `docs/test-report.md`
- Docs: `docs/implementation-reviews/webclient-timeout-confirmation-implementation-review.md`
- Notes: Design document를 추가했습니다.
- Notes: mock/dummy provider 기반 timeout unknown state 기록은 구현했습니다.
- Notes: 실제 external provider confirmation 요청, admin confirmation API, OpenAPI paths는 구현하지 않았습니다.
- Notes: README와 Technical Decisions에서는 이 범위를 full confirmation 구현이 아니라 partial implementation으로만 설명합니다.

### Kafka consumer-based state transition

- Status: Not Implemented
- Implementation: 없음
- Tests: 없음
- Docs: `docs/implementation-review-notes.md`, `docs/troubleshooting.md`, `docs/test-report.md`
- Notes: 현재 outbox 상태 전이는 publisher adapter send 결과 기준입니다.
- Notes: consumer ack 기반 payment/order/outbox 상태 전이는 구현하지 않았습니다.

### Legacy outbox and notification stale PROCESSING automatic recovery

- Status: Not Implemented
- Implementation: 없음
- Tests: 없음
- Docs: `docs/runbooks/admin-recovery-runbook.md`, `docs/sql/README.md`
- Notes: 오래 머무는 `PROCESSING` 조회 SQL과 runbook 판단 절차만 있습니다.
- Notes: automatic recovery scheduler/job은 없습니다.

### Prometheus/Grafana dashboard

- Status: Not Implemented
- Implementation: 없음
- Tests: 없음
- Docs: `docs/operations/observability-alert-candidates.md`, `docs/runbooks/admin-recovery-runbook.md`
- Docs: `docs/diagrams/README.md`, `docs/test-report.md`
- Notes: Micrometer metric은 있으나 dashboard와 alert rule은 없습니다.

### Distributed tracing backend

- Status: Not Implemented
- Implementation: 없음
- Tests: 없음
- Docs: `docs/operations/observability-alert-candidates.md`
- Notes: `X-Trace-Id` request correlation은 있으나 distributed tracing backend integration은 없습니다.

### Completed retry-due batch response TODO

- Status: Mismatch Fixed
- Implementation: README TODO
- Tests: `AdminNotificationRetryControllerTest`, `NotificationRetryProcessorIntegrationTest`
- Docs: `README.md`, `docs/test-report.md`, 이 문서
- Notes: `processedCount`, `successCount`, `failedCount`, `skippedCount`, `processedEventIds` 응답은 이미 구현되어 있습니다.
- Notes: README 남은 범위에서 제거했습니다.
