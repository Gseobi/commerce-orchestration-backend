# Architecture Notes

[운영 설계 V37](../productization/operational-design-v37.md)은 모듈별 권한, 트랜잭션, 메시지 실패 처리와 자원 측정 기준을 정의합니다.

현재 모듈 경계, 의존 방향, 테이블 관계를 정리한 문서입니다.

이 프로젝트의 architecture 핵심은 주문 이후 흐름을 여러 service가 서로 직접 얽히는 구조로 만들지 않고, `CommerceOrchestrationService`가 후속 처리 흐름을 제어하되 각 domain은 자기 상태와 저장소를 소유하도록 나누는 것입니다.

## 1. Architecture Intent

- order는 주문 생성과 상태 전이를 소유합니다.
- orchestration은 payment / settlement / notification / outbox / audit 흐름을 조합하되, 각 domain repository를 직접 주입하지 않습니다.
- payment는 provider 연동 추상화와 승인/취소 기록을 담당합니다.
- settlement는 정산 요청 기록과 실패 지점을 담당합니다.
- notification은 알림 요청, 실패 정책, retry 상태를 담당합니다.
- outbox는 후속 이벤트 저장, publish, retry, dead-letter 전환을 담당합니다.
- audit은 분기, 실패, 재처리 지점을 추적합니다.
- admin은 전체 orchestration 재실행이 아니라 실패한 하위 처리 단위의 명시적 복구 API를 제공합니다.

최근 reliability hardening 이후 architecture 관점의 추가 기준은 아래와 같습니다.

- `PaymentService`는 `paymentRequestId` 기준으로 idempotent replay를 처리합니다.
- `NotificationRetryProcessor`와 outbox publisher는 Java `synchronized`가 아니라 DB 조건부 상태 전이를 통해 처리 권한을 선점합니다.
- `OutboxPublisherService`는 `KafkaTemplate`을 직접 알지 않고 `OutboxEventPublisher` interface에 의존합니다.
- `KafkaOutboxEventPublisher`는 `infrastructure/kafka` adapter로 분리되어 `KafkaTemplate` 발행과 timeout/failure 변환을 담당합니다.
- `CommerceRecoveryMetrics`는 `common.metrics`에 둔 운영 관측성 wrapper이며, 각 service가 `MeterRegistry`를 직접 흩뿌리지 않도록 감쌉니다.

## 2. Dependency Direction

권장 의존 방향은 아래와 같습니다.

- `controller -> facade/service -> repository`
- `orchestration -> domain application contract`
- 다른 domain의 repository를 직접 주입해서 흐름을 제어하지 않습니다.
- repository 패키지를 외부에 공개하는 방식보다 `*.api` 공개 계약을 통해 협력하는 방식을 우선합니다.
- Spring Modulith의 `@NamedInterface("api")`와 `allowedDependencies`를 통해 module boundary를 명시합니다.
- outbox, admin, orchestration은 `common::metrics` 공개 계약에만 의존하고 서로의 내부 구현체를 직접 참조하지 않습니다.

## 3. Current Assets

- [draw.io 원본](/docs/diagrams/source/commerce_orchestration_overall_architecture.drawio)
- [PNG 이미지](/docs/diagrams/png/commerce_orchestration_overall_architecture.png)
- [PDF 문서](/docs/diagrams/pdf/commerce_orchestration_overall_architecture.pdf)

## 4. Reliability Hardening View

최근 보강에서는 주문 이후 흐름 전체를 새로 비동기화하기보다, 기존 orchestration 흐름 위에 중복 요청과 재처리 동시 실행을 제어하는 장치를 추가했습니다.

주요 보강 지점은 다음과 같습니다.

- `paymentRequestId` 기반 결제 승인 멱등성
- notification retry의 `PROCESSING` claim
- outbox publish의 `PROCESSING` claim
- `OutboxPublisherService`와 Kafka 발행 adapter 분리

![Reliability hardening overview](/docs/diagrams/png/commerce_orchestration_reliability_hardening_overview.png)

- [draw.io 원본](/docs/diagrams/source/commerce_orchestration_reliability_hardening_overview.drawio)
- [PDF 문서](/docs/diagrams/pdf/commerce_orchestration_reliability_hardening_overview.pdf)

## 5. Reference Assets

- [reference draw.io](/docs/diagrams/source/commerce_orchestration_overall_architecture_reference.drawio)
- [reference PNG](/docs/diagrams/png/commerce_orchestration_overall_architecture_reference.png)
- [reference PDF](/docs/diagrams/pdf/commerce_orchestration_overall_architecture_reference.pdf)

## 6. Current Scope

- controller
- orchestration
- payment / settlement / notification
- outbox
- audit
- admin
- common
- merchant (merchant/store와 membership 내부 공개 계약)
- security / config / auth (mode 분리, OIDC 검증, demo 발급)

### P0 Foundation Boundary

`merchant::api`는 `MerchantApplication`과 `MerchantAccessApplication`을 공개합니다.
repository/entity는 merchant 내부 소유이며 store 조회는 merchantId를 조건으로 제한합니다.
security 내부 HTTP adapter/controller는 검증된 OIDC identity로 `merchant::api`의 READ authorize를 호출합니다.
그 뒤 단일 스토어 GET을 merchant-scoped application 계약으로 조회합니다. merchant 내부 repository는 참조하지 않습니다.
기존 order/payment/notification/outbox에는 merchant ownership이 없으므로 전체 tenant 격리를 주장하지 않습니다.
[현재 상태](/docs/project-status.md)와 [OIDC 구현 범위](/docs/productization/oidc-resource-server.md)를 참고합니다.

## 7. Table Relation Overview

- [draw.io 원본](/docs/diagrams/source/commerce_orchestration_table_relation_overview.drawio)
- [PNG 이미지](/docs/diagrams/png/commerce_orchestration_table_relation_overview.png)
- [PDF 문서](/docs/diagrams/pdf/commerce_orchestration_table_relation_overview.pdf)

이 다이어그램은 기존 V1~V6 orchestration 테이블의 logical relation overview입니다.
V7의 merchants/stores와 V8의 merchant_memberships는 이미지에 포함하지 않습니다.
전체 최신 스키마의 source of truth는 `src/main/resources/db/migration`이며 [SQL Guide](/docs/sql/README.md)에서 목록을 확인합니다.

도식은 `order_id` 중심의 운영/상태 추적 구조이며, 후속 V9 owner/order FK 및 V10 owner/store FK는
migration 파일에서 확인합니다.

## 8. Why This Matters

HB2의 V9는 owner 제약을 추가하고 기존 7개 entity는 `LegacyCommerceEntity` + SQLRestriction으로
LEGACY row만 조회합니다. tenant 동적 권한이나 RLS가 아니라 기존 전역 경로의 차단 장치입니다.
outbox/notification bulk claim도 LEGACY 조건을 유지합니다. HB3의 tenant writer 공개는 별도 gate입니다.
HB3b 내부 writer는 `merchant::api`의 활성 store 잠금·snapshot 계약만 사용하며,
V10 owner/store FK와 조건부 취소를 적용합니다. HTTP 및 기존 orchestration에서는 호출하지 않습니다.

커머스 거래 흐름에서는 결제, 정산, 알림, 이벤트 발행이 모두 같은 실패 의미를 가지지 않습니다.

따라서 architecture의 목표는 모든 후속 처리를 하나의 거대한 service에 밀어 넣는 것이 아니라, orchestration은 흐름을 제어하고 각 domain은 자기 상태와 복구 기준을 소유하도록 분리하는 것입니다.

이 구조를 통해 실패 지점을 추적하고, 재시도/보상/수동 개입 대상을 하위 처리 단위로 좁힐 수 있습니다.

## 9. Reliability Hardening Structure

### Payment Idempotency

`CommerceOrchestrationService`는 payment approve 호출 시 `"ORDER-" + orderId + "-PAYMENT-APPROVE"` 형식의 deterministic `paymentRequestId`를 넘깁니다.

`PaymentService`는 approve 시작 시 `paymentRequestId`로 기존 payment를 먼저 조회합니다. 기존 row가 있으면 provider를 다시 호출하지 않고 기존 payment 기준 `PaymentResponse`를 반환합니다. 기존 row가 없을 때만 provider approve를 호출하고 payment row를 저장합니다.

`providerTransactionId` 컬럼과 repository 조회 메서드는 외부 provider callback 멱등성 확장을 위한 준비 지점입니다. 현재 callback API와 callback 처리 flow는 구현되어 있지 않습니다.

### Notification / Outbox Claim

Notification retry와 Outbox publish는 둘 다 DB 상태 조건 기반 claim을 사용합니다.

- notification: `RETRY_SCHEDULED -> PROCESSING -> SENT / RETRY_SCHEDULED / MANUAL_INTERVENTION_REQUIRED`
- outbox: `READY / RETRY_WAIT -> PROCESSING -> PUBLISHED / RETRY_WAIT / DEAD_LETTER`

claim은 조건부 update 결과로 판단합니다.

- update count `1`: 처리 권한 획득
- update count `0`: 이미 다른 실행자가 선점했거나 더 이상 대상 상태가 아니므로 skip

Java `synchronized`를 쓰지 않는 이유는 scheduler와 admin/manual retry가 같은 JVM 안에서만 실행된다는 보장이 없기 때문입니다. 다중 인스턴스나 운영자 수동 실행까지 고려하면 프로세스 내부 락보다 DB row 상태 전이가 더 명확한 조정 지점입니다.

### Outbox Publisher Adapter

```text
OutboxPublisherService
  -> OutboxEventPublisher
      -> KafkaOutboxEventPublisher
          -> KafkaTemplate
```

`OutboxPublisherService`는 outbox 상태 전이, retry count, backoff, dead-letter 정책을 담당합니다. Kafka 발행 세부 구현과 failure message truncation은 `KafkaOutboxEventPublisher`가 담당합니다.

SaaS hardening 이후 orchestration은 `OrderEventType`만 전달하고 outbox가 topic/JSON을 생성합니다.
publisher port는 entity 대신 `OutboxPublishMessage` immutable snapshot을 받습니다.
orchestration→infrastructure 의존과 infrastructure→outbox::entity 의존을 제거하고 entity 공개를 폐쇄했습니다.
현재 payload에 tenant를 추가한 것은 아닙니다. [보강 계획](/docs/productization/saas-hardening-plan.md)을 참고합니다.

### Observability Boundary

`CommerceRecoveryMetrics`는 outbox publish, notification retry, admin recovery 결과를 counter로 기록하는 공통 wrapper입니다. metric/log는 상태 전이 책임을 대체하지 않고, 처리 결과를 관측하기 위한 보조 장치입니다.

![Observability recovery architecture](/docs/diagrams/png/commerce_orchestration_observability_recovery_architecture.png)

이 다이어그램은 `OutboxPublisherService`, `NotificationRetryProcessor`, `AdminReprocessingService`에서 발생한 복구 이벤트가 `CommerceRecoveryMetrics`, structured log, audit log, SQL inspection, admin recovery runbook으로 이어지는 관측성 경계를 보여줍니다.

metric tag에는 `eventId`, `orderId`, `paymentRequestId` 같은 high-cardinality 값을 넣지 않습니다. 이 값들은 필요한 경우 structured log field로만 제한적으로 남깁니다. payload, token, authorization header, secret 값은 metric/log에 남기지 않습니다.

운영 해석 기준과 alert/dashboard 후보는 [Observability Alert Candidates & Metric Naming](/docs/operations/observability-alert-candidates.md)에 별도로 정리합니다. 이 문서는 dashboard나 alert rule이 구현되었다고 주장하지 않습니다.

![Outbox publisher adapter](/docs/diagrams/png/commerce_orchestration_outbox_publisher_adapter.png)

- [draw.io 원본](/docs/diagrams/source/commerce_orchestration_outbox_publisher_adapter.drawio)
- [PDF 문서](/docs/diagrams/pdf/commerce_orchestration_outbox_publisher_adapter.pdf)
