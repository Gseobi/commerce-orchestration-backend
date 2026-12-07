# Docs Index

`docs`는 commerce-orchestration-backend의 설계 의도, 처리 흐름, 다이어그램, 테스트, 운영 참고 자료를 정리한 문서 모음입니다.

이 프로젝트는 주문 이후 payment · settlement · notification · outbox publish 흐름을 단순 기능 호출이 아니라, 상태 전이·실패 분기·보상 처리·재처리 경로가 보이는 orchestration 구조로 설명하는 것을 목표로 합니다.

최근 reliability hardening 범위에서는 `paymentRequestId` 기반 결제 멱등성,
notification/outbox `PROCESSING` claim, Outbox publisher adapter 분리가 추가되었습니다.
자세한 설계와 검증 결과는 Architecture Notes, Flow Notes, Diagram Guide, Test Report에 나누어 정리합니다.

## Current Baseline / 현재 상태

새 제품 기능보다 [SaaS Hardening Plan](productization/saas-hardening-plan.md)의 결합도·tenant·IdP·복구 보강을 우선합니다.
[Product Readiness Review](productization/product-readiness-review.md)에서 모듈별 잔여 설계·트레이드오프·출시 blocker를 확인합니다.

현재는 제품화 P0 진행 중입니다. merchant/store(V7), membership(V8), OIDC Resource Server는
main 기준 OIDC 스토어·주문 상세·정산 DLQ 조회, 주문 생성과 DLQ 재등록을 제공합니다.
V18은 내부 초기 운영자 등록과 회수·감사까지 지원합니다. 공개 membership 관리 API와 실제 IdP 연결은 후속 범위입니다.
V9 ownership 제약/LEGACY guard와 [HB3a 내부 tenant 주문 header 조회](productization/tenant-order-read-boundary.md)는 구현했습니다.
[HB3b 내부 주문 생성·취소](productization/tenant-order-write-boundary.md)를 구현했습니다.
[가맹점 승인 → 정산 요청 데모](flows/tenant-settlement-request.md)에서 Kafka 발행, 중복 처리 및 lease 복구 범위를 확인합니다.
[수신처 고정](productization/tenant-notification-recipient-binding.md), [Credential 참조](productization/merchant-credential-reference.md), [운영자 등록·회수](productization/merchant-membership-lifecycle.md)의 구현 범위를 확인할 수 있습니다.
[Project Status](project-status.md)를 최신 구현 안내의 entrypoint로 사용합니다.
[문서 감사 보고서](verification/documentation-current-state-audit.md)는 이번 점검 범위와 수치를 기록합니다.
delivery별 test report는 당시 snapshot이며 현재 전체 테스트 수와 혼동하지 않습니다.

## 1. Recommended Order

처음 보는 사람 기준 권장 읽기 순서는 아래입니다.

1. [Productization Roadmap](/docs/productization/README.md)
   현재 구현 기준선, 제품 목표, 목표 모듈 경계, 단계별 개발 순서와 완료 기준을 확인합니다.
2. [Module Delivery Playbook](/docs/productization/module-delivery-playbook.md)
   기능별 branch, PR, 검증, 보고 절차와 dependency/security 승인 기준을 확인합니다.
3. [Architecture Notes](/docs/architecture/README.md)
   모듈 경계, 의존 방향, 테이블 관계와 publisher adapter / DB claim 설계를 먼저 확인합니다.
4. [Flow Notes](/docs/flows/README.md)
   주문 이후 payment / settlement / notification / outbox 흐름, 멱등성 replay, retry/publish claim 상태 전이를 확인합니다.
5. [Technical Decisions](/docs/technical-decisions/README.md)
   orchestration reliability 관련 기술 선택 이유, trade-off, 구현/테스트 근거, Future Scope 경계를 확인합니다.
6. [Technical Discussion Points](/docs/technical-discussion/commerce-orchestration-technical-discussion-points.md)
   기술 검토 Q&A 형태로 orchestration, idempotency, compensation, outbox, observability 설계 근거를 확인합니다.
7. [Design Notes](/docs/design-notes.md)
   compensation, notification policy, outbox reliability, DB 상태 기반 claim을 선택한 이유를 확인합니다.
8. [Payment Timeout Confirmation Flow](/docs/flows/payment-timeout-confirmation-flow.md)
   WebClient timeout 이후 외부 결제 상태가 불명확한 경우의 confirmation 설계를 확인합니다. 현재는 mock/dummy provider 기반 unknown state 기록만 구현되어 있습니다.
9. [WebClient Timeout Confirmation Implementation Review](/docs/implementation-reviews/webclient-timeout-confirmation-implementation-review.md)
   실제 PG 계약 없이 mock/dummy provider 기반으로 timeout confirmation을 최소 구현할 수 있는지 검토한 implementation review입니다.
10. [Provider Callback Flow Review](/docs/flows/provider-callback-flow-review.md)
   외부 payment provider callback을 지금 구현할지 검토하고, 상태 전이·멱등성·보안·테스트 영향을 Future Scope / Design Review로 확인합니다.
11. [Reliability Hardening Diagrams](/docs/diagrams/README.md#reliability-hardening-diagrams)
   paymentRequestId 기반 결제 멱등성, notification/outbox `PROCESSING` claim, Outbox publisher adapter 분리 흐름과 draw.io 원본, PNG, PDF 자산을 확인합니다.
12. [Observability Alert Candidates & Metric Naming](/docs/operations/observability-alert-candidates.md)
   현재 metric/log/audit 신호를 기준으로 alert 후보와 metric tag 원칙을 확인합니다. Prometheus/Grafana dashboard 구현은 Future Scope입니다.
13. [Test Report](/docs/test-report.md)
   실제로 검증한 범위, reliability hardening 테스트 결과, 아직 검증하지 않은 범위를 구분합니다.
14. [Verification Matrix](/docs/verification-matrix.md)
   구현 위치, 테스트 커버리지, 문서 위치, 현재 상태를 한 표로 대조합니다.
15. [AI-assisted Development & Verification](/docs/ai-assisted-development.md)
   AI Agent 활용 범위와 개발자 주도 검증 기준을 확인합니다.
16. [Claim Audit](/docs/verification/claim-audit.md)
   주요 포트폴리오 claim이 코드, 테스트, 문서 어디에 근거하는지 확인합니다.
17. [Agent Guides](/docs/agent-guides/README.md)
   Codex / AI Agent 작업 규칙, branch workflow, architecture boundary, documentation claim, testing verification 기준을 확인합니다.
18. [Repository Readability Audit](/docs/verification/readability-audit.md)
   tracked text file의 readability issue와 후속 formatting recovery 범위를 확인합니다.
19. [OpenAPI / ApiDog](/docs/openapi/README.md)
   구현된 HTTP API만 포함한 ApiDog import-ready OpenAPI 파일을 확인합니다.
20. [Admin Recovery Runbook](/docs/runbooks/admin-recovery-runbook.md)
   notification retry, outbox dead-letter, `PROCESSING` 장기 체류를 metric/log/SQL/admin API 기준으로 확인하는 운영 복구 절차입니다. 관련 observability/recovery diagram은 [Diagram Guide](/docs/diagrams/README.md)에서 확인할 수 있습니다.
21. [Troubleshooting](/docs/troubleshooting.md)
   로컬 실행, 인증, Flyway, Testcontainers, retry/dead-letter 문제를 확인합니다.

## 2. Supporting Notes

- [Productization Roadmap](/docs/productization/README.md)
  제품 목표, 현재 기준선, 목표 모듈 경계와 단계별 delivery 순서를 정리합니다.
- [Module Delivery Playbook](/docs/productization/module-delivery-playbook.md)
  기능별 branch, PR, 검증, dependency 승인과 완료 보고 기준을 정리합니다.
- [Design Notes](/docs/design-notes.md)  
  현재 구조를 왜 이렇게 나눴는지, compensation / notification policy / outbox reliability / DB claim 기준을 정리합니다.
- [Technical Decisions](/docs/technical-decisions/README.md)
  기능 설명보다 orchestration reliability 선택 이유와 trade-off를 정리합니다.
- [Technical Discussion Points](/docs/technical-discussion/commerce-orchestration-technical-discussion-points.md)
  README의 Technical Discussion Points를 설계 근거, 구현 근거, 검증 근거, Boundary 형태로 확장합니다.
- [Payment Timeout Confirmation Flow](/docs/flows/payment-timeout-confirmation-flow.md)
  WebClient timeout 이후 provider approval state가 불명확한 경우의 confirmation, retry, compensation 판단 기준을 정리합니다. 현재 구현은 mock/dummy provider 기반 unknown state 기록으로 제한됩니다.
- [WebClient Timeout Confirmation Implementation Review](/docs/implementation-reviews/webclient-timeout-confirmation-implementation-review.md)
  실제 PG 계약 없이 mock/dummy provider 기반 minimal confirmation flow를 구현할 수 있는지 검토합니다.
- [Provider Callback Flow Review](/docs/flows/provider-callback-flow-review.md)
  외부 payment provider callback을 구현할지 검토하고, 필요한 상태 전이·멱등성·보안·테스트 범위를 Future Scope / Design Review로 정리합니다.
- [Observability Alert Candidates & Metric Naming](/docs/operations/observability-alert-candidates.md)
  현재 metric/log/audit 신호를 기준으로 alert 후보와 metric tag 원칙을 정리합니다. Prometheus/Grafana dashboard 구현은 Future Scope입니다.
- [SQL Guide](/docs/sql/README.md)  
  Flyway migration과 운영 점검용 SQL 문서의 역할을 구분합니다.
- [Verification Matrix](/docs/verification-matrix.md)
  README/docs의 구현 주장과 실제 코드/테스트 위치를 빠르게 대조합니다.
- [AI-assisted Development & Verification](/docs/ai-assisted-development.md)
  AI Agent를 생산성 도구로 사용한 범위와 개발자 주도 검증 기준을 정리합니다.
- [Claim Audit](/docs/verification/claim-audit.md)
  README/docs의 주요 claim이 실제 코드, 테스트, 문서 어디에 근거하는지 정리합니다.
- [Agent Guides](/docs/agent-guides/README.md)
  Codex / AI Agent가 따라야 하는 repository-level working rules와 상세 guide index를 정리합니다.
- [Repository Readability Audit](/docs/verification/readability-audit.md)
  tracked text file의 reviewability 점검 결과와 후속 formatting recovery 순서를 정리합니다.
- [OpenAPI / ApiDog](/docs/openapi/README.md)
  `docs/openapi/openapi.yaml` import와 local server 사용 기준을 정리합니다.
- [Admin Recovery Runbook](/docs/runbooks/admin-recovery-runbook.md)  
  notification retry, outbox dead-letter, admin recovery 실패를 metric/log/SQL/admin API 기준으로 점검하는 절차입니다.

## 3. Diagram Status

현재 포함된 자산:

- overall architecture
- overall architecture reference
- order orchestration flow
- outbox retry / dead-letter flow
- notification retry / manual intervention flow
- table relation overview
- reliability hardening overview
- payment idempotency flow
- notification / outbox processing claim flow
- outbox publisher adapter

권장 읽기 흐름은 architecture에서 모듈/테이블 관계를 먼저 보고, 
flows에서 order / outbox / notification recovery와 reliability hardening flow를 확인한 뒤, Diagram Guide에서 source / PNG / PDF 자산을 직접 여는 순서입니다.
