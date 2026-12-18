# Project Status / 현재 구현 기준선

- 구현 기준: V36 판매 조건 버전·주문별 복구 판단 감사·재출고 사전 점검. 공개 HTTP 범위는 OpenAPI를 따릅니다.
- 제품화 단계: `P0 In Progress`. 실서비스 출시 완료가 아닙니다.

## Implemented / 구현된 범위

| 영역 | 현재 구현 | 아직 없는 범위 |
|---|---|---|
| 주문 이후 흐름 | payment/settlement/notification/outbox 상태 전이, 보상, retry/dead-letter, admin recovery | 실제 PG 환불·callback·confirmation |
| Merchant foundation | merchant/store, timezone, 수동 검토 기본값과 V36 주문별 정책 버전·판단 감사 | 영업 시간·휴일·사업자별 자동 복구 정책 |
| Membership | V8, VIEWER READ / OPERATOR READ·WRITE, revoke/정지 차단, V18 내부 OPERATOR 초기 등록·회수·감사 | 가입·초대·공개 membership 관리 API |
| OIDC security | RS256, 고정 JWKS, issuer/audience/claim/typ 검증, canonical actorId | 실제 IdP 연결, 로그인 UI/client, 즉시 token revoke |
| Tenant boundary | 스토어·주문 상세·정산 DLQ 조회, V9 owner/LEGACY guard, 내부 주문 조회·생성·결제 전 취소 및 V10 스토어 snapshot | 운영 수신처 전송 검증, 정산 지급 및 SaaS HTTP 전파 |
| 가맹점 정산 요청 | 승인·감사·outbox 원자 저장, Kafka 발행, `REQUESTED` 멱등 기록, relay lease 회수, DLQ 조회·재등록 HTTP, 운영자 권한 확인 및 성공 감사, V13 알림 intent | 지급·대사 |
| 가맹점 알림·credential | V14 전용 worker, V15 수신처 참조, V16 provider credential 참조, V17 발송 대상 고정·활성 재확인 | 정산 발송 채널·수신처 주소 해석, 비밀 저장소 연동 |
| 운영 | Micrometer counter, structured log, audit, SQL/runbook, Testcontainers | dashboard/alert rule, legacy outbox 및 알림의 stale PROCESSING 자동 회수 |
| 배송 | 결제 확정 주문의 전량 출고 준비·취소와 재출고 사전 점검 | 배송지 저장·송장·운송사 추적 |
| 상품·재고 | OIDC 판매 조건 조회·버전 조건부 수정, 내부 상품/SKU·옵션 조합·주문 라인 가격 snapshot, V26 예약·확정·해제·이동 이력, OIDC 임계치·이력·발행 복구, Kafka 수신과 웹훅 | 상품 등록/라인 주문/재고 보정 HTTP, 운영 수신처 검증, 비용/SLO 검증 |

`Verified`는 해당 테스트 시나리오가 통과했다는 의미입니다. 실제 provider 운영,
전체 multi-tenant API 격리, 장애 없는 운영이나 무취약성을 보장하지 않습니다.

## Authentication Modes / 인증과 접근 범위

| Mode | Token 발급·검증 | HTTP 접근 |
|---|---|---|
| `disabled` (기본) | demo 발급 bean 없음 | GET `/actuator/health`, `/error` 외 차단 |
| `demo` | 호출자가 username/role을 지정하는 데모 JWT | local/test/integration-test opt-in. 기존 주문 JWT, 전역 admin ADMIN 보호 |
| `oidc` | 외부 access token 검증만 수행. authority 자동 매핑 없음 | 스토어·주문 상세·정산 DLQ 조회는 READ, 주문 생성·정산 DLQ 재등록은 WRITE membership 필요. 유효 token도 legacy business/admin `403` |

`demo`는 production identity가 아닙니다. `prod`/`production` + demo는 startup 실패입니다.
OIDC에서 invalid/missing token은 protected 요청에 `401`이며, token의 role/scope/merchantId로
권한을 만들지 않습니다. OIDC 업무 경로는 [스토어 조회](productization/merchant-tenant-http-access.md), [주문 상세](productization/tenant-order-read-boundary.md), [주문 생성](productization/tenant-order-write-boundary.md#oidc-주문-생성), [정산 DLQ 조회·재등록](flows/tenant-settlement-request.md#운영자-http), [재고 운영](productization/tenant-stock-shortage.md) 등을 포함합니다.
외부 JWKS rotation은 fixture로 검증했지만 demo signing-key rotation은 미구현입니다.

## Local Verification / 재현 명령

Java 21과 Docker daemon이 필요합니다. Compose는 PostgreSQL `16-alpine`, Kafka `3.8.0`,
Kafka UI `v0.7.2`만 실행하며 애플리케이션은 별도 실행합니다.

```bash
docker compose up -d
SPRING_PROFILES_ACTIVE=local APP_SECURITY_MODE=demo ./gradlew bootRun
```

`.env`는 Docker Compose 치환용이며 `bootRun`이 자동으로 로딩한다고 가정하지 않습니다.
실제 secret/token을 CLI 이력·보고서·Git에 복사하지 않습니다.

```bash
git diff --check
./gradlew --no-daemon --no-parallel test integrationTest --rerun-tasks
python3 scripts/test_report.py
docker compose ps
```

`test`는 non-integration tag suite이고 H2/mock 및 로컬 JWKS 검증 등을 포함합니다.
`integrationTest`는 별도 PostgreSQL/Kafka Testcontainers를 사용하므로 Compose DB의 데이터로
테스트하는 것이 아닙니다. XML suite time 합계는 wall time이나 부하 성능 수치가 아닙니다.
승인 적용 단계의 과거 실행 수치는 [HB3c-4 검증 보고서](verification/tenant-payment-approval-test-report.md),
capability 근거는 [Verification Matrix](verification-matrix.md)에서 확인합니다.

## Next Unit / 다음 개발 단위

[#95 설계 및 자원 사용 점검](operations/runtime-review-v36.md)에서 웹훅 회수 범위, 스케줄러 지연과 Kafka 장애 검증 순서를 확인합니다.

V36 이후에는 [진척도와 다음 작업 순서](productization/saas-progress.md)에 따라 재출고 검증과 PC 복원 리허설을 계획합니다. 정산 발행기 정책 연계, 정책 관리와 판단 이력 조회는 #95까지 반영했습니다.
아래 HB 기록은 기존 보강 흐름의 설명이며 상품·재고 구현 범위는 위 표를 따릅니다.

읽기 전용 merchant-scoped store HTTP slice와 membership adapter를 구현했습니다.
신규 기능 이전에 [SaaS Hardening](productization/saas-hardening-plan.md)을 우선합니다.
HB3a 내부 주문 조회에 이어 [HB3b 내부 생성·취소](productization/tenant-order-write-boundary.md)를 구현했습니다.
[HB3c-1 내부 결제 준비](productization/tenant-payment-preparation.md)와
[HB3c-2 성공 감사·단계 기록](productization/tenant-payment-preparation-trace.md)을 구현했습니다.
[HB3c-3 정산·알림 조회](productization/tenant-downstream-status.md)와
[HB3c-4 승인 결과 적용](productization/tenant-payment-approval.md)을 구현했습니다.
[정산 요청과 relay 복구](flows/tenant-settlement-request.md)까지 연결했습니다.
운영 승인 verifier, 가맹점 결제 HTTP, 가맹점 알림은 V14 worker를 테스트용 어댑터로 검증합니다. 실제 채널·수신처 연동과 지급·대사가 남아 있습니다.
실제 IdP는 후보 비교만 진행하며 선택·계정 생성·설치·운영 연결은 별도 승인입니다.
가맹점 주문 상세 조회와 요청 키 기반 생성을 제공합니다. 가맹점 주문 취소 HTTP, 실제 계정·가입·초대는 후속 범위입니다.
달성률과 후속 PR 순서는 [SaaS 진척도와 후속 작업](productization/saas-progress.md)에서 확인합니다.
모듈별 잔여 설계·trade-off·출시 조건은 [제품 완성도 점검](productization/product-readiness-review.md)을 참고합니다.
P0 완료 전 catalog/inventory/payment/shipping 제품 모듈을 완료로 표현하지 않습니다.

## Document Lifecycle / 문서 수명

- 현재 상태: 이 문서, [Roadmap](productization/README.md), [OIDC 구현 범위](productization/oidc-resource-server.md).
- 검증 근거: Verification Matrix/Claim Audit와 delivery별 검증 보고서.
- 과거 기록: 보고서의 base/branch/count/time은 당시 snapshot이며 덮어쓰지 않습니다.
- 계획: 설계·review의 target flow와 테스트 계획은 구현 근거가 아닙니다.
- 기존 PNG/PDF/drawio는 orchestration 기준선이며 merchant/OIDC 전체 구조를 보여주지 않습니다.
- 외부 블로그·공식 문서 링크는 참고 자료입니다. 이번 감사는 외부 사이트의 최신성/응답을 검증하지 않습니다.
