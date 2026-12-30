# commerce-orchestration-backend

소규모 사업자가 주문을 받고 재고를 예약한 뒤 결제 결과에 따라 정산과 출고를 준비할 수 있도록 돕는 Spring Boot 기반 이커머스 백엔드입니다.

**#162 이후 가맹점 운영 기능 반영 · V50** [SaaS 목표 32개](docs/productization/saas-progress.md) 중 7개를 충족하고 22개를 부분 구현했습니다. [주문 정책과 지표](docs/operations/tenant-controls.md)를 포함한 가중 점수는 18/32점(56.3%)이며 29개에 자동 검증 근거가 있습니다. [수집 장애 대응과 출시 점검](docs/operations/release-drill.md)에서 복구 판정 방법을 확인할 수 있습니다. [웹 데모 검증](docs/verification/frontend-review-151.md)과 [운영 전 점검](docs/verification/runtime-review-151.md)은 별도로 관리합니다.

[가맹점 재고 조회 데모](docs/productization/frontend.md)는 React와 TypeScript로 만든 반응형 웹입니다. 인증된 API 모드에서는 상품·SKU 등록, 상품명과 판매 조건 변경, 매장별 최초 재고와 부족 기준 설정, 입출고·실사와 수동 전표 조회를 지원합니다. Node.js 24에서 `cd frontend && npm ci && npm run dev`로 실행하면 서버 없이 샘플 재고를 볼 수 있습니다.
[가맹점 주문 조회](docs/productization/order-browser.md)에서는 생성 주문 취소, 예약 해제 확인, 내부 결제·정산 상태 조회를 지원합니다.


[가맹점 운영 대시보드](docs/productization/merchant-dashboard.md)에서 전체 매장의 주문·결제·정산 상태와 예약 수량, 부족한 매장·SKU 조합 수를 확인합니다. 7·30·90일 주문 수와 승인액은 통화별로 확인할 수 있습니다. API 조회 탭에서 매장 연결 후 **현황 새로고침**을 누르거나 60초 자동 갱신을 선택하세요.

**주문 한 건이 처리되는 과정**

1. 주문을 생성할 때 SKU별 가격과 복구 정책 버전을 고정하고 재고를 예약합니다.
2. 승인이 확인되면 재고를 차감하고 정산 요청 이벤트를 저장합니다. 결과가 불확실하면 예약을 유지합니다.
3. Kafka 소비자가 내부 정산 요청을 생성합니다. 같은 이벤트가 다시 도착해도 정산 요청은 한 건만 남습니다.
4. 재고 차감이 확정된 결제 완료 주문은 소포 하나로 출고를 준비할 수 있습니다. 실제 지급과 택배사 접수는 아직 연동하지 않았습니다.

[결제 승인과 정산 요청 실습](#settlement-demo) · [로컬 실행](#12-로컬-실행) · [검증 방법](#8-현재-검증-범위) · [운영 설계](docs/productization/operational-design-v37.md)

## 프로젝트의 출발과 제품화 방향

처음에는 주문 이후의 상태 전이, 실패 처리, 운영 복구를 검증하는 포트폴리오로 시작했습니다.
현재는 이 기반에 가맹점 권한, 상품·SKU, 주문 라인, 재고 예약을 연결해 소규모 사업자가 사용할 수 있는
이커머스 제품으로 개발하고 있습니다. [재고 부족 HTTPS 웹훅](docs/productization/stock-webhook.md)은 선택적으로 활성화합니다. [토스페이먼츠 승인·조회와 포트원 V2 조회](docs/productization/contract-payment-adapters.md)는 기본 비활성화된 내부 연동입니다. 결제창 연결, 배송사 연동과 상용 운영 검증은 후속 단계입니다.

개발자는 사내 레거시 프로젝트의 AX 전환을 전담하며 PM 역할부터 개발까지 주도한 경험을
이 프로젝트의 개발 방식에 적용하고 있습니다. 기존 흐름과 제약을 먼저 파악하고, 요구사항·작업 범위·
검증 기준을 정한 뒤 기능을 단계적으로 연결합니다. AI는 구현 초안, 테스트 보강, 문서 대조에 활용하고,
제품 방향과 설계 결정, 검증 결과의 확인은 개발자가 맡습니다.
[AI 활용과 검증 기준](docs/ai-assisted-development.md)

[현재 구현 기준선](docs/project-status.md) · [제품화 로드맵](docs/productization/README.md) · [SaaS 진척도](docs/productization/saas-progress.md)

## 현재 구현 범위

| 영역 | 제공 범위 |
|---|---|
| [주문별 복구 정책](docs/productization/recovery-and-redispatch.md) | `GET·PUT /api/merchants/{merchantId}/recovery-policy`로 신규 주문의 정산 재시도 한도를 관리합니다. READ 권한으로 `GET /api/merchants/{merchantId}/orders/{orderId}/recovery-decisions`에서 판단 사유와 처리자를 확인합니다. |
| [출고 준비와 배송지 보호](docs/productization/tenant-shipping-tracking-contract.md) | 내부 API로 출고 준비 상태를 조회하고 접수 전에 취소할 수 있습니다. [재출고 준비](docs/productization/recovery-and-redispatch.md)는 미환불·미접수 증거를 재확인하며 운영 증거 어댑터가 없으면 차단합니다. 내부 서비스는 준비된 출고에 한해 암호문을 저장하고 복호화 전에 열람 요청을 기록합니다. 운송사 응답 유실 시 원래 요청으로 조회하는 모의 테스트를 제공합니다. 운영 키 관리 서비스와 실주소 입력 경로는 연결하지 않았습니다. |
| 재고 발행 복구 | [재고 부족 발행 실패 목록과 재등록](docs/productization/tenant-stock-shortage.md#kafka-발행-실패-복구)을 가맹점 권한과 버전으로 제어합니다. |
| 웹훅 수동 확인 | OIDC READ 권한으로 [REVIEW 목록](docs/productization/stock-webhook.md#수동-확인-목록)을 조회하고 WRITE 권한으로 확인을 기록합니다. |
| 가맹점 API | OIDC로 스토어·주문 헤더·정산 DLQ를 조회하고 주문을 생성·결제 전 취소하거나 정산 DLQ를 재등록합니다. 조회는 READ, 변경은 WRITE membership을 확인합니다. [Membership 초대 수락](docs/productization/tenant-invitation-http-contract.md)은 OIDC로 확인된 수신자에게 열려 있습니다. |
| SKU 판매 조건 | OIDC READ 권한으로 `GET /api/merchants/{merchantId}/catalog/skus/{skuId}/offer`에서 판매 중지 SKU를 포함한 현재 단가·통화·판매 여부를 조회합니다. WRITE 권한으로 [버전 조건부 PUT](docs/productization/tenant-catalog-sku.md)을 수행합니다. 기존 주문 금액은 주문 시점 기준입니다. |
| 상품·재고·결제 | 내부 계약에서 SKU와 주문 당시 가격을 저장하고 재고를 예약합니다. 검증된 승인 시 차감하고, 최종 미승인과 결제 전 취소 시 해제합니다. 결제 결과가 미확정이면 예약을 유지합니다. OIDC WRITE 권한으로 스토어·SKU별 부족 임계치를 설정·변경·해제합니다. 임계치 하향 통과 이력과 발송 대기 이벤트를 같은 트랜잭션에서 저장합니다. OIDC READ 권한으로 [부족 이력](docs/productization/tenant-stock-shortage.md)을 조회할 수 있습니다. [Kafka 연계](docs/productization/tenant-stock-shortage.md)를 켜면 재고 부족 알림 요청을 중복 없이 저장합니다. 가맹점별 HTTPS 웹훅은 별도 설정으로 발송합니다. |
| 재고 조회 | [현재 가용량과 임계치](docs/productization/tenant-stock-shortage.md#현재-가용량-조회)를 감지 이력과 별도로 확인합니다. |
| 정산·알림 | 승인 후 내부 정산 요청과 알림 intent를 만들고, 재전달의 중복을 방지합니다. 알림은 수신처 UUID를 고정하고 전달 직전에 활성 상태를 다시 확인합니다. 발송 경계는 테스트용 어댑터로 검증했습니다. |
| 가맹점 운영 | 내부 초기 운영자 등록·회수와 변경 감사를 지원합니다. 수신처와 제공자 credential은 가맹점 범위의 참조로 관리합니다. |

실제 PG 실행, 운영 알림 수신처·비밀 저장소 연결, 결제 후 취소·환불과 공개 초대 발급은 후속 범위입니다.
[구현 기준선](docs/project-status.md) · [API 명세](docs/openapi/openapi.yaml) · [후속 작업](docs/productization/saas-progress.md)

[P0~P6 보안 및 운영 설계](docs/productization/operational-design-v37.md)에서 변경별 적용 조건, 장애 복구와 출시 전 검증 범위를 확인합니다.

<a id="settlement-demo"></a>

## 제품화 P0 실습 · 가맹점 결제 승인 → 정산 요청

검증된 승인은 주문 `PAID`, 결제 `APPROVED`, 감사 기록, 정산 요청 outbox를 함께 커밋합니다. Kafka consumer는 동일 요청을 다시 받아도 내부 정산 행을 한 건만 만들며, relay는 만료된 lease를 회수하고 이전 worker의 완료 처리를 차단합니다.

Java 21 GA (21.0.13.1 이상), Docker daemon, Python 3이 있는 환경에서 다음 명령으로 격리된 PostgreSQL과 Kafka를 띄워 검증합니다.

```bash
./scripts/demo-tenant-settlement.sh
```

fixture verifier를 사용하는 내부 흐름입니다. 운영 PG 연결, 가맹점 결제 HTTP API, 지급·대사는 후속 범위입니다. [데모 결과와 복구 계약](docs/flows/tenant-settlement-request.md), [확인할 테스트](docs/verification-matrix.md#tenant-settlement-request-and-relay-recovery)를 참고하세요.

---

## 1. Start Here

처음 보는 사람 기준 권장 읽기 순서는 아래입니다.

1. **문서 구조:** [Docs Index](/docs/README.md)
2. **Modulith / 패키지 구조:** [Architecture Notes](/docs/architecture/README.md)
3. **Order / Payment / Settlement 흐름:** [Flow Notes](/docs/flows/README.md)
4. **기술 선택 근거:** [Technical Decisions](/docs/technical-decisions/README.md)
5. **기술 검토 포인트:** [Technical Discussion Points](/docs/technical-discussion/commerce-orchestration-technical-discussion-points.md)
6. **설계 결정과 Trade-off:** [Design Notes](/docs/design-notes.md)
7. **구현 검토 / Boundary 판단:** [Implementation Review Notes](/docs/implementation-review-notes.md)
8. **구현-검증 매핑:** [Verification Matrix](/docs/verification-matrix.md)
9. **AI-assisted 검증 기준:**
   [AI-assisted Development & Verification](/docs/ai-assisted-development.md) / [Claim Audit](/docs/verification/claim-audit.md)
10. **Future Scope 설계:**
   [Payment Timeout Confirmation Flow](/docs/flows/payment-timeout-confirmation-flow.md) / [Provider Callback Flow Review](/docs/flows/provider-callback-flow-review.md)
11. **운영 관측성:** [Observability Alert Candidates & Metric Naming](/docs/operations/observability-alert-candidates.md)
12. **OpenAPI / ApiDog:** [OpenAPI Spec](/docs/openapi/openapi.yaml) / [OpenAPI Guide](/docs/openapi/README.md)
13. **테스트 결과 / 이슈 대응:** [Test Report](/docs/test-report.md) / [Troubleshooting](/docs/troubleshooting.md)

프로젝트 설계 의도와 구현 범위는 Velog 글에서도 정리했습니다.

- [커머스 주문 이후 흐름을 상태 전이와 Orchestration으로 설계하기](https://velog.io/@wsx2386/커머스-주문-이후-흐름을-상태-전이와-Orchestration으로-설계하기)
- [Outbox 재처리 구조에서 중복 처리와 멱등성을 설계하기](https://velog.io/@wsx2386/Outbox-%EC%9E%AC%EC%B2%98%EB%A6%AC-%EA%B5%AC%EC%A1%B0%EC%97%90%EC%84%9C-%EC%A4%91%EB%B3%B5-%EC%B2%98%EB%A6%AC%EC%99%80-%EB%A9%B1%EB%93%B1%EC%84%B1%EC%9D%84-%EC%96%B4%EB%96%BB%EA%B2%8C-%EB%B0%A9%EC%96%B4%ED%95%A0%EA%B9%8C)

draw.io 자산은 [Diagram Guide](/docs/diagrams/README.md) 기준으로 관리합니다.  
현재 overall architecture는 README 대표 이미지로만 유지하고, 세부 흐름과 테이블 관계는 Architecture Notes / Flow Notes / Diagram Guide에서 이어서 확인할 수 있습니다.

## Diagram Snapshot

이 그림은 기존 주문 이후 orchestration 기준선입니다. merchant/membership/OIDC 추가분은 포함하지 않으며,
최신 구조는 [Architecture Notes](/docs/architecture/README.md)에서 확인합니다.

![Overall architecture](/docs/diagrams/png/commerce_orchestration_overall_architecture.png)

- overall architecture PNG:  
  [commerce_orchestration_overall_architecture.png](/docs/diagrams/png/commerce_orchestration_overall_architecture.png)
- draw.io 원본:  
  [commerce_orchestration_overall_architecture.drawio](/docs/diagrams/source/commerce_orchestration_overall_architecture.drawio)
- PDF:  
  [commerce_orchestration_overall_architecture.pdf](/docs/diagrams/pdf/commerce_orchestration_overall_architecture.pdf)

### Diagrams

이 프로젝트의 주요 흐름과 최근 reliability hardening 작업은 아래 다이어그램으로 정리했습니다.

| Diagram | Purpose |
|---|---|
| [Overall Architecture](/docs/diagrams/png/commerce_orchestration_overall_architecture.png) | 주문 이후 payment, settlement, notification, outbox 흐름의 전체 구조 |
| [Notification Recovery Flow](/docs/diagrams/png/commerce_orchestration_notification_recovery_flow.png) | notification 실패 이후 retry/manual intervention 흐름 |
| [Outbox Retry / Dead Letter](/docs/diagrams/png/commerce_orchestration_outbox_retry_dead_letter.png) | outbox publish 실패 이후 retry/dead-letter 흐름 |
| [Reliability Hardening Overview](/docs/diagrams/png/commerce_orchestration_reliability_hardening_overview.png) | payment idempotency, retry claim, publisher adapter 보강 요약 |
| [Payment Idempotency Flow](/docs/diagrams/png/commerce_orchestration_payment_idempotency_flow.png) | paymentRequestId 기반 중복 결제 요청 제어 |
| [Notification / Outbox Processing Claim Flow](/docs/diagrams/png/commerce_orchestration_notification_outbox_processing_claim_flow.png) | `PROCESSING` claim 기반 중복 재처리 제어 |
| [Outbox Publisher Adapter](/docs/diagrams/png/commerce_orchestration_outbox_publisher_adapter.png) | Outbox 상태 관리와 Kafka 발행 구현 분리 |

![Reliability hardening overview](/docs/diagrams/png/commerce_orchestration_reliability_hardening_overview.png)

---

## 2. Snapshot

- **실행 환경** — Java 21 GA 21.0.13.1 이상과 Spring Boot 4.0.10을 사용합니다. CI와 애플리케이션 시작 시 JVM 버전을 검사합니다.
- **모듈 경계** — Spring Modulith의 `*.api` 공개 계약과 `ApplicationModules.verify()`로 의존 방향을 검증합니다.
- **데이터와 메시지** — PostgreSQL에 거래 상태와 발행할 이벤트를 함께 기록하고 Flyway로 스키마를 관리합니다. Kafka 발행 실패와 소비 실패는 별도로 추적합니다.
- **운영 관측** — [로컬 측정 도구](docs/operations/local-runtime-probe.md)로 health 응답 지연과 JVM·컨테이너 자원 사용량을 비교할 수 있습니다. 주문 처리 용량은 별도 부하 테스트로 확인해야 합니다.

---

## 3. 이 레포가 현재 증명하는 것

- 주문 이후 후속 작업을 controller 단위로 흩뿌리지 않고 orchestration service에서 흐름 중심으로 제어합니다.
- 주문 상태 전이는 묵시적 처리 대신 명시적 상태 변경으로 기록됩니다.
- payment / settlement / notification / outbox 실패를 서로 다른 정책으로 분기합니다.
- `paymentRequestId` 기준 결제 멱등성으로 동일 승인 요청 replay 시 provider 중복 호출을 방지합니다.
- settlement 실패는 payment cancel compensation 흐름으로 처리합니다.
- notification 실패는 `AUTO_RETRY`, `MANUAL_INTERVENTION`, `IGNORE` 정책으로 분기합니다.
- `RETRY_SCHEDULED` notification event는 `PROCESSING` claim 이후 due processor를 통해 재처리할 수 있습니다.
- outbox를 통해 후속 이벤트 발행을 분리하고, `READY` / `RETRY_WAIT` event를 `PROCESSING`으로 선점한 뒤 publish합니다.
- Outbox 상태 관리와 Kafka 발행 구현을 `OutboxEventPublisher` adapter로 분리했습니다.
- 운영자는 전체 orchestration 재실행이 아니라 실패한 하위 처리 단위를 admin 재처리 API로 복구할 수 있습니다.
- Spring Modulith 기준으로 domain module의 공개 API와 내부 구현 경계를 검증합니다.
- Testcontainers 기반 PostgreSQL / Kafka integration test로 주요 상태 전이와 복구 흐름을 검증합니다.

### Reliability Hardening

최근 보강에서는 주문 이후 흐름에서 발생할 수 있는 중복 요청과 재처리 동시 실행 가능성을 줄이기 위해 `paymentRequestId` 기반 결제 멱등성, notification/outbox `PROCESSING` claim, Outbox publisher adapter 분리를 추가했습니다.

- **Payment Idempotency:** 같은 `paymentRequestId`로 승인 요청이 반복되면 provider를 다시 호출하지 않고 기존 payment 기준 응답을 반환합니다.
- **Notification Retry Claim:** due `RETRY_SCHEDULED` event를 `PROCESSING`으로 선점한 실행자만 retry 처리를 수행하고, 선점 실패는 skipped로 집계합니다.
- **Outbox Publisher Adapter:** `OutboxPublisherService`는 retry/dead-letter 상태 전이만 담당하고, Kafka 발행은 `KafkaOutboxEventPublisher`가 담당합니다.
- **Outbox Publish Claim:** `READY` / `RETRY_WAIT` event를 `PROCESSING`으로 선점한 뒤 publish해 중복 발행 가능성을 줄입니다.

### Observability & Recovery Notes

- Outbox publish, notification retry, admin recovery 경계에 Micrometer counter와 key-value structured log를 추가했습니다.
  전체 관측/복구 흐름은 [Observability Recovery Architecture Diagram](/docs/diagrams/png/commerce_orchestration_observability_recovery_architecture.png)에서 확인할 수 있습니다.
- 이 지표와 로그는 retry/dead-letter 증가, claim skipped, admin recovery 결과를 확인하기 위한 운영 관측성 기준입니다.
- alert 후보와 metric tag 기준은 [Observability Alert Candidates & Metric Naming](/docs/operations/observability-alert-candidates.md)에 정리했습니다.
  [Prometheus 경보 5개와 Grafana 패널 8개](ops/observability/README.md)를 제공합니다. 로컬 수집 경로는 기본 비활성화하며 운영 배포와 경보 전달은 별도로 검증해야 합니다.
- 자세한 복구 절차는 [Admin Recovery Runbook](/docs/runbooks/admin-recovery-runbook.md)에서 확인할 수 있습니다.

---

## 4. 문제 정의

커머스 주문 이후에는 결제 승인, 정산 요청, 알림 발송, 이벤트 발행, 실패 복구가 이어집니다.

실제 운영 환경에서는 모든 후속 처리가 한 번에 성공하지 않습니다.
예를 들어 결제는 성공했지만 정산 요청이 실패하거나,
거래 자체는 완료됐지만 알림 발송 또는 후속 이벤트 발행만 실패할 수 있습니다.
이때 중요한 문제는 단순 rollback이 아니라,
어느 단계까지 성공했는지, 어디서 실패했는지,
어떤 단위로 재처리할 수 있는지를 명확히 남기는 것입니다.

이 레포는 주문 이후 후속 흐름을 여러 controller와 ad-hoc service 호출에 분산시키지 않고, 명시적 상태 전이와 운영 복구 경로가 보이는 orchestration backend로 정리하는 것을 목표로 합니다.

현재 기준선은 아래와 같습니다.

- 기존 demo 업무 흐름의 외부 진입점은 `OrderController`입니다. disabled/oidc에서는 차단됩니다.
- 인증용 `AuthController`는 explicit demo mode에서만 생성되는 JWT 발급 보조 엔드포인트입니다.
- OIDC 스토어·주문 상세·정산 DLQ 조회는 READ, 정산 DLQ 재등록은 WRITE membership을 DB에서 확인합니다. [정산 DLQ 요청 예시](docs/flows/tenant-settlement-request.md#운영자-http)를 참고하세요.
- `CommerceOrchestrationService`는 주문 이후 흐름 제어를 담당합니다.
- `NotificationRetryProcessor`는 `RETRY_SCHEDULED` notification event의 due retry 처리를 담당합니다.
- `payment`, `settlement`, `notification`, `outbox`, `audit`는 각자 자기 repository를 내부 service가 소유합니다.
- 결제 provider는 `PaymentProviderClient` 인터페이스 아래 `mock` / `external` 구현으로 분리되어 있습니다.
- outbox는 `READY / RETRY_WAIT -> PROCESSING -> PUBLISHED / RETRY_WAIT / DEAD_LETTER` 상태를 사용합니다.
- settlement 실패와 notification 실패는 동일 보상 정책으로 처리하지 않습니다.
- admin은 `notification-events`, `outbox-events` 단위로 명시적 재처리를 수행할 수 있습니다.
- DB 스키마의 source of truth는 Flyway migration입니다.

---

## 5. 핵심 설계

### Business Flow

1. `POST /api/orders`로 주문을 생성합니다.
2. `POST /api/orders/{orderId}/orchestrate`가 호출되면 orchestration이 시작됩니다.
3. payment 승인 후 주문을 `PAID`로 전이합니다.
4. settlement 요청 후 주문을 `SETTLEMENT_REQUESTED`로 전이하고 outbox event를 남깁니다.
5. notification 요청 후 주문을 `NOTIFICATION_REQUESTED`로 전이하고 outbox event를 남깁니다.
6. 최종적으로 `COMPLETED`, 또는 실패 분기에 따라 `FAILED` / `CANCELLED`로 종료합니다.

### Module Intent

- `order`  
  주문 생성, 상태 전이, 외부 비즈니스 진입 facade
- `orchestration`  
  흐름 제어, orchestration step 기록, notification retry processor 조합
- `payment`  
  결제 승인/취소와 provider 연동 추상화
- `settlement`  
  정산 요청 기록
- `notification`  
  알림 요청 기록, 실패 정책, retry 상태 관리
- `outbox`  
  이벤트 저장, 재시도, publish, dead-letter 전환
- `audit`  
  분기/재실행/실패 기록
- `admin`  
  notification / outbox 운영 재처리 API
- `common`  
  공통 응답, 예외, 공통 기반 타입

### Dependency Direction

- `controller -> facade/service -> repository`
- `orchestration -> domain application contract`
- 다른 domain의 repository를 직접 주입해서 흐름을 제어하지 않습니다.
- repository 패키지를 외부에 공개하는 방식보다 `*.api` 공개 계약을 통해 협력하는 방식을 우선합니다.
- Spring Modulith의 `@NamedInterface("api")`와 `allowedDependencies`를 통해 module boundary를 명시합니다.

### 왜 이런 구조를 택했는가

- 주문 이후 거래 흐름은 payment, settlement, notification, outbox publish처럼 서로 다른 실패 가능성과 복구 기준을 가진 단계로 이어지기 때문에, 흐름 제어를 한곳에 모아 분기와 종료 조건을 읽기 쉽게 유지합니다.
- 상태 전이와 보상 경로를 명시적으로 남겨 "어디까지 성공했고, 어디서 실패했으며, 어떤 단위로 복구할 수 있는가"를 추적 가능하게 만듭니다.
- settlement 실패는 거래 정합성에 영향을 주는 실패로 보고 payment cancel compensation까지 연결합니다.
- notification 실패는 거래 자체를 되돌릴 실패가 아니므로 단순 rollback 대신 retry / manual intervention / ignore 정책으로 분리합니다.
- outbox를 별도 관리해 후속 publish의 재시도와 dead-letter 전환을 비즈니스 처리와 분리합니다.
- 각 domain의 내부 구현을 숨기고, orchestration은 공개된 application contract만 조합하도록 구성합니다.

---

## 6. Payment Provider 구조

`PaymentProviderClient`는 두 구현 중 하나가 설정으로 선택됩니다.

- `mock`  
  `MockPaymentProviderClient`  
  기본 모드입니다. `PAYMENT_PROVIDER_MOCK_FAILURE_TOKEN`이 description에 포함되면 실패를 시뮬레이션합니다.
  `PAYMENT_TIMEOUT_UNKNOWN`이 description에 포함되면 실제 PG 연동이 아닌 mock unknown scenario로
  payment를 `CONFIRMATION_REQUIRED` 상태로 남깁니다.
- `external`  
  `ExternalPaymentProviderClient`  
  `baseUrl`, `apiKey`, `approvePath`, `cancelPath`, `connectTimeout`, `readTimeout`를 사용합니다.

현재 external 구현은 실제 연동을 붙일 수 있는 골격과 오류 매핑까지 포함하지만, provider별 상세 error mapping과 retry policy는 후속 과제입니다.

결제 승인 흐름은 orchestration에서 생성한 deterministic key인
`"ORDER-" + orderId + "-PAYMENT-APPROVE"`를 `paymentRequestId`로 전달합니다.
같은 주문 orchestration replay에서는 동일 key가 유지되며,
이미 저장된 payment가 있으면 provider approve를 다시 호출하지 않습니다.
`providerTransactionId` 컬럼과 조회 포트는 외부 callback 멱등성 확장을 위한 준비 지점이며,
callback flow 자체는 아직 구현하지 않았습니다.

---

## 7. Outbox / Compensation / Recovery 기준

### Outbox

- outbox event는 settlement / notification 후속 publish용으로 저장됩니다.
- publisher는 `nextAttemptAt`이 지난 `READY`, `RETRY_WAIT` 이벤트만 발행 대상으로 가져옵니다.
- 발행 전 DB 조건부 update로 `PROCESSING` 상태를 선점한 이벤트만 publish합니다.
- 실제 Kafka 발행은 `OutboxEventPublisher` 구현체인 `KafkaOutboxEventPublisher`가 담당합니다.
- publish 실패 시 `retryCount`, `failureCode`, `failureReason`, `nextAttemptAt`이 갱신됩니다.
- `maxRetryCount`를 초과하면 `DEAD_LETTER`로 전환됩니다.

### 발행 결과가 불확실하거나 소비에 실패한 경우

- 기존 자동 Outbox 배치는 선점과 완료를 별도 트랜잭션으로 처리하고 그 사이에 Kafka로 전송합니다. 90초가 지난 `PROCESSING`은 `PUBLISH_OUTCOME_UNKNOWN`으로 격리합니다. 재등록 전에 실제 처리 여부를 대조합니다.
- 테넌트 소비자는 재시도 가능한 오류에 대해 1초 간격으로 두 번 더 시도합니다. JSON 처리 오류는 바로 격리합니다. `tenant_consumer_failures`에는 토픽·파티션·오프셋·오류 유형·기록 시각만 저장하므로 원문 확인은 브로커 보존 기간 안에 진행합니다.
- 정산 발행, 재고 발행, 웹훅은 활성화한 작업별로 전용 스케줄러를 사용합니다. 웹훅은 한 주기에 해당 가맹점의 만료 건을 최대 20건까지 회수합니다.

### 기존 결제의 중복 요청 처리

주문을 선점하고 PAYMENT_PENDING을 커밋한 뒤 트랜잭션 밖에서 PG를 호출합니다. 처리 중 같은 주문을 다시 요청하면 현재 상태를 반환합니다.
프로세스 종료로 결과가 남지 않았다면 [결제 대사 절차](docs/flows/payment-timeout-confirmation-flow.md)에 따라 외부 원장을 먼저 확인합니다.

### Compensation

- settlement 실패:  
  결제 취소가 확인되면 주문을 `CANCELLED`로 마무리합니다. 미확정 시 `FAILED` 상태에서 PG 대사를 기다립니다.
- notification 실패:  
  payment/settlement를 되돌리지 않고 notification policy에 따라 `AUTO_RETRY`, `MANUAL_INTERVENTION`, `IGNORE`로 분기합니다.

### Notification Recovery

- `AUTO_RETRY`  
  notification event를 `RETRY_SCHEDULED`로 남기고, `nextAttemptAt` 이후 due processor가 재처리할 수 있습니다.
- `MANUAL_INTERVENTION`  
  운영자 확인이 필요하며 notification event를 `MANUAL_INTERVENTION_REQUIRED`로 남깁니다.
- `IGNORE`  
  현재 범위에서 주문 완료를 막지 않아도 되는 실패로 보고 `IGNORED` 처리합니다.

`NotificationRetryProcessor`는 due retry 대상만 조회하고, 처리 전 `PROCESSING` claim을 획득한 이벤트만 처리합니다.

- 성공 시 notification event를 `SENT`로 전환하고 order를 `COMPLETED`로 복구합니다.
- future retry event는 처리하지 않습니다.
- claim에 실패한 due event는 중복 실행으로 보고 `skippedCount`로 집계합니다.
- 반복 실패 시 backoff 재스케줄 또는 `MANUAL_INTERVENTION_REQUIRED` 전환을 수행합니다.

기본 설정에서는 `notification.retry.scheduler.enabled=false`로 비활성화되어 있습니다.  
속성을 켜면 property-gated `NotificationRetryScheduler`가 `NotificationRetryProcessor`를 주기적으로 호출합니다.  
운영자는 `POST /api/admin/notification-events/retry-due`로 due notification retry batch를 수동 실행할 수 있습니다.
응답은 `status`, `processedCount`, `successCount`, `failedCount`, `skippedCount`, `processedEventIds`를 포함합니다.

### Admin Reprocessing

- `POST /api/admin/notification-events/{id}/retry`  
  notification 실패 건을 재전송 성공으로 처리하고 주문을 `COMPLETED`로 복구합니다.
  응답은 `eventId`, `orderId`, `action=RETRY`, `result=SUCCESS`, `previousStatus`, `currentStatus`, `message`를 포함합니다.
- `POST /api/admin/notification-events/{id}/ignore`  
  무시 가능한 notification 실패 건을 `IGNORED`로 정리하고 주문을 `COMPLETED`로 복구합니다.
  응답은 `eventId`, `orderId`, `action=IGNORE`, `result=IGNORED`, `previousStatus`, `currentStatus`, `message`를 포함합니다.
- `POST /api/admin/outbox-events/{id}/retry`  
  `DEAD_LETTER` outbox event만 대상으로 즉시 재발행을 시도합니다.
  응답은 `eventId`, `aggregateId`, `eventType`, `action=RETRY_DEAD_LETTER`, `result`,
  `previousStatus`, `currentStatus`, `retryCount`, `failureCode`, `failureReason`, `message`를 포함합니다.

세 admin 재처리 API는 선택적 request body로 `operatorId`, `reason`을 받을 수 있습니다.
기존처럼 body 없이 호출해도 동작하며,
body가 없거나 값이 비어 있으면 audit detail에는 `operatorId=unknown`, `reason=not-provided`가 기록됩니다.
`operatorId`와 `reason`은 trim/truncate 후 audit detail에만 반영하고 metric tag나 log field에는 넣지 않습니다.

현재 admin 재처리는 전체 orchestration 재실행이 아니라, 실패한 하위 처리 단위를 명시적으로 복구하는 방식입니다.

---

## 8. 현재 검증 범위

이 레포는 "흐름 제어와 실패 처리 구조가 실제로 동작하는가"를 현재 기준으로 아래까지 검증합니다.

- `./gradlew compileJava`  
  메인 소스 컴파일 확인
- `./gradlew test`  
  H2 + MockMvc 중심 단위/흐름 검증
- `./gradlew integrationTest`  
  PostgreSQL/Kafka Testcontainers 기반 통합 검증

현재 실제 구현 및 검증 범위는 아래를 포함합니다.

- order create / detail / flow API
- demo mode의 JWT 발급 및 `/api/**` 보호; OIDC 검증과 legacy 경로 차단
- orchestration happy path
- settlement failure compensation
- notification failure 분기와 ignore policy
- admin notification / outbox reprocessing
- outbox publish 상태 전이
- PostgreSQL / Kafka 기반 outbox happy path integration test
- PostgreSQL / Kafka 기반 outbox retry -> dead-letter integration test
- notification AUTO_RETRY due processor
- RETRY_SCHEDULED notification event 재처리
- retry 성공 시 notification `SENT` 및 order `COMPLETED` 복구
- future retry event skip
- 반복 실패 시 retry backoff 또는 `MANUAL_INTERVENTION_REQUIRED` 전환
- Spring Modulith `ApplicationModules.verify()` 기반 module boundary 검증

### CI와 전체 회귀 검증

[GitHub Actions](.github/workflows/ci.yml)는 `build-and-test` 작업에서 [변경 범위](scripts/ci_scope.py)를 계산합니다. 모듈 변경은 영향받는 테스트를 선택하고 DB 마이그레이션은 전체 검증을 실행합니다. 루트 README만 변경한 PR은 실행 대상에서 제외합니다.

Docker가 실행 중인 환경에서 전체 테스트를 다시 실행하려면 아래 명령을 사용합니다.

```bash
python3 -B -m unittest discover -s scripts -p 'test_*.py'
./gradlew clean test integrationTest
```

| 검증 대상 | 기본 | 통합 | 결과 |
|---|---:|---:|---|
| [#151 V46 재출고·복원 전체 회귀](https://github.com/Gseobi/commerce-orchestration-backend/actions/runs/52224085357/job/161496552226) | 222 | 255 | 통과 |
| [#107 OIDC 입력 제한](https://github.com/Gseobi/commerce-orchestration-backend/actions/runs/50240709882) | 88 | 39 | 통과 |
| [#108 배송지 저장 제약과 전체 회귀](https://github.com/Gseobi/commerce-orchestration-backend/actions/runs/50240862199) | 206 | 223 | 통과 |

각 결과는 병합 전 해당 PR에서 실행한 기록입니다. 운영 IdP와 KMS, 실제 배송사 연동은 검증 범위에 포함되지 않습니다.

---

## 9. 문서와 다이어그램 위치

- 문서 진입점: [Docs Index](/docs/README.md)
- 구조 설명: [Architecture Notes](/docs/architecture/README.md)
- 흐름 설명: [Flow Notes](/docs/flows/README.md)
- 다이어그램 가이드: [Diagram Guide](/docs/diagrams/README.md)

현재 아래 draw.io 자산을 관리합니다.

- overall architecture
- overall architecture reference
- order orchestration flow
- outbox retry / dead-letter flow
- notification retry / manual intervention flow
- table relation overview

---

## 10. 아직 남은 범위

아래는 현재도 후속 과제로 유지하는 항목입니다.

- 실제 payment provider별 timeout / retry / error mapping 고도화
- WebClient timeout 이후 provider confirmation flow 설계 문서: [Payment Timeout Confirmation Flow](/docs/flows/payment-timeout-confirmation-flow.md)
  현재는 mock/dummy provider 기반 `CONFIRMATION_REQUIRED` 상태 기록까지만 구현되어 있습니다.
  실제 external provider confirmation 요청, admin confirmation API, OpenAPI path는 Future Scope입니다.
- provider callback flow 구현 판단 문서: [Provider Callback Flow Review](/docs/flows/provider-callback-flow-review.md)
  현재는 Future Scope / Design Review이며 production code, OpenAPI path, automated test로 구현되어 있지 않습니다.
- notification 채널별 retry policy 세분화
- dead-letter 이벤트의 운영 자동화
- refresh token / demo signing-key rotation / user store 연동
- admin 레벨 재처리 / 재검증 API 고도화
- provider callback API와 full WebClient timeout confirmation flow 구현

제품화 과정에서 거래 상태, 보상, 재시도와 운영 복구의 근거를 남깁니다. 주문·재고·결제 기능을 확장할 때도 이 검증 기준을 적용합니다.

---

## 11. Technical Discussion Points

이 프로젝트의 주요 설계 선택은 아래 관점에서 설명할 수 있습니다.
상세 설계 근거, 구현 근거, 검증 근거, Boundary는 [Technical Discussion Points](/docs/technical-discussion/commerce-orchestration-technical-discussion-points.md)와 [Technical Decisions](/docs/technical-decisions/README.md)에서 확인할 수 있습니다.

### 1. 왜 Orchestration 구조를 선택했는가

주문 이후에는 payment, settlement, notification, outbox publish처럼  
서로 다른 실패 가능성과 복구 기준을 가진 후속 흐름이 이어집니다.

이 흐름을 각 service에 흩뿌리면  
어디까지 성공했고, 어디서 실패했으며, 어떤 단위로 복구할 수 있는지 파악하기 어렵습니다.

그래서 `CommerceOrchestrationService`를 중심으로 전체 흐름을 읽히게 만들고,  
각 domain은 공개 API 계약을 통해 협력하도록 분리했습니다.

### 2. 왜 실패를 하나로 처리하지 않았는가

payment 실패, settlement 실패, notification 실패, outbox publish 실패는  
주문 전체에 미치는 영향이 다릅니다.

payment 실패는 주문 완료를 막아야 하지만,  
notification 실패는 주문 자체를 되돌리기보다 retry, manual intervention, ignore 정책으로 분리하는 편이 더 자연스럽습니다.

따라서 실패를 단순 exception으로만 처리하지 않고,  
상태와 재처리 기준으로 남기는 구조를 선택했습니다.

### 3. 이 프로젝트가 증명하는 Backend 역량

- 상태 전이 중심의 거래 흐름 설계
- 실패 지점별 보상 / 재시도 / 수동 개입 분리
- Outbox 기반 후속 이벤트 발행 분리
- Spring Modulith 기반 module boundary 검증
- Testcontainers 기반 PostgreSQL / Kafka integration test
- 운영자가 복구할 수 있는 admin reprocessing 흐름

---

## 12. 로컬 실행

### Prerequisites

- Java 21 GA (21.0.13.1 이상). `java -version`과 `./gradlew --version`에서 실제 실행 JVM을 확인합니다.
- Docker

### Quick Start

```bash
docker compose up -d
SPRING_PROFILES_ACTIVE=local APP_SECURITY_MODE=demo ./gradlew bootRun
```

기본 로컬 값은 아래를 사용합니다.

- PostgreSQL: `jdbc:postgresql://localhost:5432/commerce_orchestration`
- Kafka 호스트 접속은 `localhost:9092`, Compose 내부 접속은 `kafka:29092`입니다.
- Kafka UI: `http://localhost:8085`
- payment provider mode: `mock`

Compose는 DB·Kafka·Kafka UI의 호스트 포트를 `127.0.0.1`에만 바인딩합니다. `.env.example`을 참고해 환경변수를 맞출 수 있습니다.

### Authentication Modes / 인증 범위

기본 mode는 `disabled`이며 health/error 이외의 요청을 차단합니다.
기존 token 발급·주문·admin API는 `APP_SECURITY_MODE=demo`와 local/test profile에서만 사용합니다.
`prod` 또는 `production` profile과 demo 조합은 시작 시 거부됩니다.

`APP_SECURITY_MODE=oidc`는 `OIDC_ISSUER`, `OIDC_AUDIENCE`, `OIDC_JWK_SET_URI`를 모두 요구합니다.
토큰은 최대 8192자, `sub`는 최대 120자입니다. 공개키 조회 전에 식별자의 제어문자, `sub` 앞뒤 공백, 비어 있는 audience 항목을 거부합니다.
설정한 HTTPS JWKS로 RS256 서명과 발급자·대상·유효 시간을 검증합니다. `typ`은 `at+jwt` 또는 `application/at+jwt`를 허용합니다.
demo token 발급 bean은 생성하지 않으며 token role을 전역 ADMIN 권한으로 매핑하지 않습니다.
OIDC는 스토어·주문 상세·정산 DLQ 조회에 active READ membership을, 주문 생성·결제 전 취소·정산 DLQ 재등록에 WRITE membership을 확인합니다.
주문 상세는 `GET /api/merchants/{merchantId}/orders/{orderId}`에서 해당 가맹점의 주문 헤더를 반환합니다. 주문 생성은 `POST /api/merchants/{merchantId}/orders`와 UUID `Idempotency-Key`로 요청합니다. [주문 생성 요청 예시](docs/productization/tenant-order-write-boundary.md#oidc-주문-생성)를 참고하세요.
결제 전 주문 취소는 `POST /api/merchants/{merchantId}/orders/{orderId}/cancel`에서 처리합니다.
기존 주문/business/admin API는 계속 차단합니다. demo ADMIN도 merchant slice에 접근할 수 없습니다.
구현 경계는 [Merchant HTTP Access](docs/productization/merchant-tenant-http-access.md)와 [Tenant Order Read](docs/productization/tenant-order-read-boundary.md)를 참고합니다.
실제 IdP 연결, 전체 거래 tenant ownership, refresh token/계정 관리 완료를 의미하지 않습니다.
설정·검증 범위: [OIDC Resource Server](docs/productization/oidc-resource-server.md).

### External Payment Provider 골격 확인

```bash
SPRING_PROFILES_ACTIVE=local \
APP_SECURITY_MODE=demo \
PAYMENT_PROVIDER_MODE=external \
PAYMENT_PROVIDER_BASE_URL=http://localhost:8089 \
./gradlew bootRun
```

---

## 13. DB Schema / Migration

DB 스키마는 Flyway migration을 기준으로 관리합니다.

- [V40 배송지 열람 요청 감사](src/main/resources/db/migration/V40__shipment_address_audit.sql) · [V39 Kafka 소비 실패 검토](src/main/resources/db/migration/V39__consumer_failure_reviews.sql)
- [V38 배송지 암호문](src/main/resources/db/migration/V38__shipment_address_envelopes.sql) — 출고 준비 상태와 가맹점·주문 소유 관계를 확인하고 동일 버전 덮어쓰기와 키 참조 재사용을 차단합니다.
- [V37 Kafka 소비 실패 격리](src/main/resources/db/migration/V37__quarantine_kafka_consumer_failures.sql) · [V36 주문별 복구 정책](src/main/resources/db/migration/V36__snapshot_order_recovery_policy.sql)
- 초기 스키마: [V1__init.sql](src/main/resources/db/migration/V1__init.sql)
- outbox retry / dead-letter 변경: [V2__outbox_retry_dead_letter.sql](src/main/resources/db/migration/V2__outbox_retry_dead_letter.sql)
- notification admin policy 변경: [V3__notification_admin_policy.sql](src/main/resources/db/migration/V3__notification_admin_policy.sql)
- 가맹점 소유권 및 주문 스냅샷: [V9](src/main/resources/db/migration/V9__commerce_ownership_boundary.sql) · [V10](src/main/resources/db/migration/V10__tenant_order_store_snapshot.sql)
- 가맹점 수신처·credential 참조: [V15](src/main/resources/db/migration/V15__tenant_notification_recipient_bindings.sql) · [V16](src/main/resources/db/migration/V16__merchant_provider_credential_references.sql)
- 알림 수신처 고정·운영자 감사: [V17](src/main/resources/db/migration/V17__tenant_notification_pinned_recipient.sql) · [V18](src/main/resources/db/migration/V18__merchant_membership_audit.sql)

애플리케이션 기본/로컬/통합 테스트 프로필은 Flyway를 적용한 뒤 JPA `ddl-auto=validate`로 매핑 정합성을 확인합니다.  
단위 테스트용 `test` 프로필만 H2 `create-drop`과 `flyway disabled`를 유지합니다.

운영 점검용 SQL은 `docs/sql`에 정리되어 있습니다.

- [SQL Guide](/docs/sql/README.md)
- [Outbox Operations](/docs/sql/outbox-operations.sql)

---

## 14. Notification 운영 정책

- `AUTO_RETRY`  
  일시적 실패로 간주하며 notification event를 `RETRY_SCHEDULED`로 남깁니다.  
  due 시점이 된 이벤트는 `NotificationRetryProcessor`를 통해 재처리되며, scheduler는 기본 비활성 상태에서 property로 활성화할 수 있습니다.
  운영자는 `POST /api/admin/notification-events/retry-due`로 동일 trigger를 수동 실행할 수 있고, batch 처리 결과 요약과 처리된 event id 목록을 함께 반환합니다.
- `MANUAL_INTERVENTION`  
  운영자 확인이 필요하며 notification event를 `MANUAL_INTERVENTION_REQUIRED`로 남깁니다.
- `IGNORE`  
  현재 범위에서 주문 완료를 막지 않아도 되는 실패로 보고 `IGNORED` 처리합니다.

현재 mock 분기 기준은 아래 description 토큰으로 시뮬레이션합니다.

- `FAIL_NOTIFICATION_RETRY`
- `FAIL_NOTIFICATION_MANUAL`
- `FAIL_NOTIFICATION_IGNORE`
- `FAIL_NOTIFICATION`

---

## 15. Blog / Notes

- Velog: [커머스 주문 이후 흐름을 상태 전이와 Orchestration으로 설계하기](https://velog.io/@wsx2386/커머스-주문-이후-흐름을-상태-전이와-Orchestration으로-설계하기)
  - 주문 이후 결제, 정산, 알림, Outbox 흐름을 상태 전이와 Orchestration 관점에서 정리한 대표 설계 글입니다.
- Velog: [Outbox 재처리 구조에서 중복 처리와 멱등성을 설계하기](https://velog.io/@wsx2386/Outbox-%EC%9E%AC%EC%B2%98%EB%A6%AC-%EA%B5%AC%EC%A1%B0%EC%97%90%EC%84%9C-%EC%A4%91%EB%B3%B5-%EC%B2%98%EB%A6%AC%EC%99%80-%EB%A9%B1%EB%93%B1%EC%84%B1%EC%9D%84-%EC%96%B4%EB%96%BB%EA%B2%8C-%EB%B0%A9%EC%96%B4%ED%95%A0%EA%B9%8C)
  - Outbox와 Retry 구조에서 발생할 수 있는 중복 요청, 동시 재처리, 중복 publish 가능성을 `paymentRequestId`와 `PROCESSING` claim으로 제어한 과정을 정리한 심화 글입니다.
- 기술 글 모음: [개발 노트](https://velog.io/@wsx2386/백엔드-포트폴리오-글-모음-운영형-Backend-문제를-구조로-풀어낸-기록)

---

## 16. Docs

- [Docs Index](/docs/README.md)
- [Architecture Notes](/docs/architecture/README.md)
- [Flow Notes](/docs/flows/README.md)
- [Technical Decisions](/docs/technical-decisions/README.md)
- [Technical Discussion Points](/docs/technical-discussion/commerce-orchestration-technical-discussion-points.md)
- [Diagram Guide](/docs/diagrams/README.md)
- [Design Notes](/docs/design-notes.md)
- [Verification Matrix](/docs/verification-matrix.md)
- [AI-assisted Development & Verification](/docs/ai-assisted-development.md)
- [Claim Audit](/docs/verification/claim-audit.md)
- [OpenAPI Spec](/docs/openapi/openapi.yaml)
- [OpenAPI Guide](/docs/openapi/README.md)
- [Test Report](/docs/test-report.md)
- [Troubleshooting](/docs/troubleshooting.md)
- [SQL Guide](/docs/sql/README.md)
