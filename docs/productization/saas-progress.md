# SaaS 진척도와 검증 현황

2026-12-30 · #162 병합본과 Phase O~S 반영 · V50

**구현 18 / 32점 (56.3%)** · 목표 전체 충족 7개, 부분 충족 22개, 점수 미부여 3개입니다.
[로드맵](README.md)의 번호 순서대로 전체 충족 1점, 구현과 테스트가 있는 일부 기능 0.5점, 그 외 0점입니다.
#115의 14.5점에서 배송지 키 폐기와 재시도 검증(#148, P6.3)에 0.5점을 더했습니다.
재출고와 복원 강화는 기존 부분 점수에 포함됩니다. 실제 PG 연결 코드는 전용 검증 전까지 0점입니다.

| 단계 | 점수 | 구현률 | 다음 충족 조건 |
|---|---:|---:|---|
| P0 제품 기반 | 2.5 / 4 | 62.5% | 운영 인증 및 거래 전 구간 격리 |
| P1 상품·주문·재고 | 5 / 5 | 100% | 내부 이벤트 범위 충족. 외부 전달은 P2에서 평가 |
| P2 알림 | 1.5 / 4 | 37.5% | 수신처·시간대 정책과 발송 결과 처리 |
| P3 결제 | 3 / 6 | 50% | 서명 콜백·환불·자동 대사 |
| P4 복구 | 2 / 4 | 50% | 정책별 실행 범위와 환불 통제 |
| P5 배송 | 1.5 / 4 | 37.5% | 운송사 접수·송장·추적·알림 |
| P6 출시 운영 | 2.5 / 5 | 50% | 경보·복구 목표·사용량 통제 |

## 검증과 출시 판단

- [#160 전체 CI](https://github.com/Gseobi/commerce-orchestration-backend/actions/runs/52452594681)에서 Python 25건, 기본 231건, 통합 265건이 통과했습니다. 521건은 당시 회귀 시험 수입니다.
- 아래 표에서 한 가지 이상 자동 검증 근거가 있는 목표는 **29 / 32개 (90.6%)**입니다. 부분 기능도 한 번만 세며 코드 커버리지나 전체 요구사항 통과율로 사용하지 않습니다.
- 내부 기능 종료 조건은 **P1 한 단계**에서 충족했습니다. 동시 주문 경쟁, 예약 재시도와 해제, 가맹점별 부족 이력 READ 및 임계치 WRITE를 확인했습니다. P0가 남아 있어 제품 출시 승인은 보류합니다. [운영 준비도](../verification/runtime-review-151.md)에서 보안·DB·Kafka·JVM 실측 과제를 확인합니다.
- [프론트엔드 검토](../verification/frontend-review-151.md)의 18건과 빌드는 별도 검증입니다. 가맹점 현황 화면은 배송 P5나 P6 운영 모니터링 점수에 가산하지 않습니다.

## 32개 목표별 근거

표의 테스트명은 저장소 내 클래스입니다. 점수가 없는 항목은 인접 구현과 남은 조건을 구분했습니다.

| 목표 | 점수 | 검증 근거와 한계 |
|---|---:|---|
| P0.1 사업자·스토어 | 1 | [MerchantFoundationIntegrationTest](../../src/test/java/io/github/gseobi/commerce/orchestration/integration/MerchantFoundationIntegrationTest.java) · 소유권, 상태, 시간대와 기본 정책 |
| P0.2 인증·권한 | 0.5 | [OidcApplicationIntegrationTest](../../src/test/java/io/github/gseobi/commerce/orchestration/security/OidcApplicationIntegrationTest.java) · 토큰 및 멤버십 검증. 운영 IdP 미연결 |
| P0.3 테넌트 격리 | 0.5 | [CommerceOwnershipMigrationIntegrationTest](../../src/test/java/io/github/gseobi/commerce/orchestration/integration/CommerceOwnershipMigrationIntegrationTest.java) · 기존 거래 분리. 모든 비동기 경로 검토 필요 |
| P0.4 비밀 참조 | 0.5 | [ProviderCredentialReferenceIntegrationTest](../../src/test/java/io/github/gseobi/commerce/orchestration/integration/ProviderCredentialReferenceIntegrationTest.java) · 참조 범위 검증. 운영 저장소 미연결 |
| P1.1 상품·옵션 | 1 | [TenantCatalogSkuIntegrationTest](../../src/test/java/io/github/gseobi/commerce/orchestration/integration/TenantCatalogSkuIntegrationTest.java) · SKU와 판매 조건 |
| P1.2 주문 라인 | 1 | [TenantOrderCommandIntegrationTest](../../src/test/java/io/github/gseobi/commerce/orchestration/integration/TenantOrderCommandIntegrationTest.java) · 가격 변경 후 원본 스냅샷 유지 |
| P1.3 재고 원장 | 1 | [TenantStockBalanceIntegrationTest](../../src/test/java/io/github/gseobi/commerce/orchestration/integration/TenantStockBalanceIntegrationTest.java) · 가용량과 수량 관리 |
| P1.4 예약·해제 | 1 | [TenantStockReservationIntegrationTest](../../src/test/java/io/github/gseobi/commerce/orchestration/integration/TenantStockReservationIntegrationTest.java) · 경쟁 요청 한 건 성공, 재시도와 종료 전이 |
| P1.5 부족 이벤트 | 1 | [TenantStockShortageIntegrationTest](../../src/test/java/io/github/gseobi/commerce/orchestration/integration/TenantStockShortageIntegrationTest.java), [OidcApplicationIntegrationTest](../../src/test/java/io/github/gseobi/commerce/orchestration/security/OidcApplicationIntegrationTest.java) · 임계치 교차·중복 방지·권한 |
| P2.1 발송 계약 | 0.5 | [TenantSettlementNotificationTemplateRendererTest](../../src/test/java/io/github/gseobi/commerce/orchestration/notification/service/TenantSettlementNotificationTemplateRendererTest.java) · 정산 템플릿 범위 |
| P2.2 외부 채널 | 0 | 재고 웹훅은 이메일·SMS·메신저 후보에서 제외 |
| P2.3 수신 설정 | 0.5 | [TenantNotificationRecipientBindingIntegrationTest](../../src/test/java/io/github/gseobi/commerce/orchestration/notification/service/TenantNotificationRecipientBindingIntegrationTest.java) · 수신처 고정. 방해 금지 시간 미적용 |
| P2.4 발송 결과 | 0.5 | [TenantNotificationWorkerIntegrationTest](../../src/test/java/io/github/gseobi/commerce/orchestration/notification/service/TenantNotificationWorkerIntegrationTest.java) · 재시도와 검토. 수신 확인·대체 발송 필요 |
| P3.1 제공자 선택 | 1 | [TenantPaymentProviderBindingServiceTest](../../src/test/java/io/github/gseobi/commerce/orchestration/payment/service/TenantPaymentProviderBindingServiceTest.java) · 환경·기능별 등록과 선택 |
| P3.2 계정 연결 | 0.5 | [ProviderCredentialReferenceIntegrationTest](../../src/test/java/io/github/gseobi/commerce/orchestration/integration/ProviderCredentialReferenceIntegrationTest.java) · 활성 참조와 운영 자격 증명 분리 |
| P3.3 결제 계약 | 0.5 | [TenantPaymentApprovalIntegrationTest](../../src/test/java/io/github/gseobi/commerce/orchestration/orchestration/service/TenantPaymentApprovalIntegrationTest.java) · 승인 반영. 전체·부분 환불 미완 |
| P3.4 서명 콜백 | 0.5 | [합성 서명·중복·금액 대조](../../src/test/java/io/github/gseobi/commerce/orchestration/payment/provider/SyntheticPaymentCallbackVerifierTest.java). DB 중복 방지 포함, 운영 수신 제외 |
| P3.5 확인·대사 | 0.5 | [OrderOutboxHappyPathIntegrationTest](../../src/test/java/io/github/gseobi/commerce/orchestration/integration/OrderOutboxHappyPathIntegrationTest.java) · 강제 종료와 V45 수동 검토. 기존 주문 전용이며 자동 대사 미구현 |
| P3.6 실제 PG | 0 | ContractPaymentVerifier 연결 코드만 확인. 계약·MID 기반 호출 제외 |
| P4.1 영업 정책 | 0.5 | [요일·휴일·야간 접수](../../src/test/java/io/github/gseobi/commerce/orchestration/merchant/service/MerchantOrderHoursTest.java). 주문 외 정책 미적용 |
| P4.2 실패별 판단 | 0.5 | [RecoveryDecisionTest](../../src/test/java/io/github/gseobi/commerce/orchestration/merchant/api/RecoveryDecisionTest.java) · 정산 재시도와 검토. 자동 환불 상한 필요 |
| P4.3 정책 이력 | 0.5 | [TenantOrderCommandIntegrationTest](../../src/test/java/io/github/gseobi/commerce/orchestration/integration/TenantOrderCommandIntegrationTest.java) · 주문별 버전과 근거 보존. 적용 대상 확대 필요 |
| P4.4 작업 회수 | 0.5 | [TenantSettlementLeaseIntegrationTest](../../src/test/java/io/github/gseobi/commerce/orchestration/outbox/service/TenantSettlementLeaseIntegrationTest.java) · 정산 회수. 장기 처리 중인 알림 등 잔여 경로 존재 |
| P5.1 출고 정보 | 0.5 | [TenantPaymentApprovalIntegrationTest](../../src/test/java/io/github/gseobi/commerce/orchestration/orchestration/service/TenantPaymentApprovalIntegrationTest.java) · 취소·재출고·주소 이력. 송장 번호 미연결 |
| P5.2 운송사 계약 | 0.5 | [CarrierRecoveryTest](../../src/test/java/io/github/gseobi/commerce/orchestration/shipping/service/CarrierRecoveryTest.java) · 접수 결과 불명 시 조회. 실제 발송 작업 미연결 |
| P5.3 운송사 추적 | 0 | 실제 어댑터와 콜백 또는 주기 조회 필요 |
| P5.4 배송 알림 | 0.5 | [배송 전이·알림 요청 저장](../../src/test/java/io/github/gseobi/commerce/orchestration/orchestration/service/TenantPaymentApprovalIntegrationTest.java). 실제 발송 제외 |
| P6.1 운영 관측 | 0.5 | [지표 노출과 경보 설정](../../ops/observability/README.md), 지표 이름 대조 테스트. [#159 CI](https://github.com/Gseobi/commerce-orchestration-backend/actions/runs/52450825432)에서 합성 지표 수집·경보 규칙·패널 조회 통과. 운영 전달 미검증 |
| P6.2 복원 | 0.5 | [StockRestoreIntegrationTest](../../src/test/java/io/github/gseobi/commerce/orchestration/integration/StockRestoreIntegrationTest.java) · V45→V46 전환과 30개 테이블 대조. 서비스 재개·재해 복구 미검증 |
| P6.3 남용 방지·보존 | 0.5 | [ShippingBoundaryTest](../../src/test/java/io/github/gseobi/commerce/orchestration/shipping/service/ShippingBoundaryTest.java) · 만료 키 폐기·재시도 및 복원 암호문 접근 거부. 요청량 제한과 운영 키 폐기 미검증 |
| P6.4 운영 절차 | 0.5 | [수집 SLO 판정과 복구 절차](../operations/release-drill.md) 및 [장애 재현 시험](../../scripts/test_slo.py). 실서비스 복구 훈련은 미완료 |
| P6.5 비용·한도 | 0.5 | [일일 주문 한도와 동시성](../../src/test/java/io/github/gseobi/commerce/orchestration/integration/TenantOrderCommandIntegrationTest.java). 비용·타 자원 제외 |

## #151 이후 변경과 다음 작업 순서

#153의 V46 복원, #154의 Kafka 장애 격리, #155의 가맹점별 정산 알림 제한 시간, #156의 브라우저 4개 폭 검증은 기존 부분 점수에 포함합니다.
[#157 CI](https://github.com/Gseobi/commerce-orchestration-backend/actions/runs/52440071553)는 Python 21건, 기본 224건, 통합 261건을 통과했습니다.
#158~160은 Spring Boot 수집과 합성 대시보드 조회를 분리 검증했습니다. 실제 주문 트래픽에서 경보 전달부터 조치까지 이어지는 증거는 없어 P6.1은 부분 충족입니다.

### Phase E 재산정과 Phase I 반영

| 시점 | 전체·부분·미충족 | 구현 점수 | 자동 검증 근거 | 전체 충족률 |
|---|---|---|---|---|
| #160 | 7·17·8 | 15.5/32 (48.4%) | 24/32 (75%) | 7/32 (21.9%) |
| F~H 포함 | 7·18·7 | 16/32 (50%) | 25/32 (78.1%) | 7/32 (21.9%) |

F는 OIDC와 가맹점의 식별자 공백 처리 차이를 보완하고 권한 사용 직전 소속과 상태를 재확인합니다. 모든 비동기 경로의 격리나 운영 IdP 검증을 완료하지 않아 P0.2·P0.3은 유지합니다.
G는 연결 풀 부하 종료 후 연결 반환을 확인합니다. 단순 조회량에서 주문 처리량을 추정하지 않습니다.
H는 누락을 포함한 수집 예산과 현재 복구 상태를 독립 판정하는 실행 코드와 자동 시험을 추가해 P6.4만 0.5점 가산합니다. 주문 성공률 SLO나 출시 승인은 별도입니다.

### Phase J~N

[#161 CI](https://github.com/Gseobi/commerce-orchestration-backend/actions/runs/52691915897) 기준 16점에서 [주문 접수·이벤트 운영](../operations/tenant-controls.md)의 P3.4·P4.1·P6.5에 각각 0.5점을 더했습니다. 전체 충족은 7개로 동일합니다. 정산·재고 부족 발행 격리와 주문 지표는 기존 부분 점수에 포함합니다.

### Phase O~S

[#162 CI](https://github.com/Gseobi/commerce-orchestration-backend/actions/runs/52706671508) 이후 P5.4에 0.5점을 추가했습니다. 합성 콜백 영속화, 소비자 입력 검증, 비용 추정과 영업시간 편집은 기존 부분 점수에 포함합니다. [운영 절차](../operations/tenant-controls.md)를 참고하세요.

1. V47~50 데이터 복원과 알림 요청의 재처리·폐기 정책을 검증합니다. 기존 복원 시험은 V46까지입니다.
2. P2.2 외부 채널, P3.6 실제 PG, P5.3 운송사 추적은 점수 미부여 상태입니다. 계약 의존 호출은 보류합니다.

## #55 이후 증감 근거

| 근거 | 변화 | 판단 |
|---|---:|---|
| #55 기준 | 9점 | 기존 28.1%의 기준점은 `159ccf3`입니다. |
| #56~57 | +1.5 | 원장 +0.5, [예약과 결제 결과 연결](tenant-line-order-payment-outcomes.md) +1. 승인 시 확정, 최종 미승인과 결제 전 취소 시 해제, 결과 미확정 시 유지합니다. |
| #59~60 | +0.5 | [PC 복원 및 업그레이드 기록](../verification/docker-backlog-test-report.md)을 반영했습니다. V29 운영 복구는 아직 검증하지 않았습니다. |
| #61, #63~68 | +1 | P1.5의 기준은 가맹점·SKU별 임계치와 알림 이벤트입니다. [감지·조회·설정·Kafka 수신·복구](tenant-stock-shortage.md)를 구현했습니다. [웹훅](stock-webhook.md)은 상용 채널 점수에 중복 반영하지 않습니다. |
| #69~76 | +0.5 | #71 [옵션 조합](sku-options.md)으로 P1.1을 채웠습니다. 가용량 조회, REVIEW 조회·확인, 격리 DB 복원은 기존 목표의 보강입니다. |
| #77 | +0.5 | P5.1 중 결제 확정 주문의 shipment와 parcel을 저장합니다. 운송사에 접수하지 않습니다. |
| #78~85 | 0 | 판매 조건 버전 관리, 출고 취소와 복원 검증은 기존 목표를 보강했습니다. |
| #86~87 | +1 | [복구 판단과 감사](recovery-and-redispatch.md)에 각각 0.5점입니다. 주문에 고정한 정책과 판단 근거를 보존합니다. 자동 실행과 환불 통제까지 확인하지 않아 부분 구현으로 계산합니다. |
| #88 | 0 | 재출고 사전 점검은 외부 증거가 필요한 단계에서 멈춥니다. 신규 송장이나 접수 실적에 포함하지 않습니다. |
| #89~104 | 0 | 정책 이력과 정산 발행 연계는 P4의 기존 부분 점수에 포함합니다. 자동 환불과 전 장애 유형 처리는 남아 있습니다. |
| #105 | +0.5 | P5.2 CarrierPort에 접수·취소·조회 계약과 경계 테스트가 있습니다. 발송 작업 연결 전까지 부분 점수만 부여합니다. |
| #106~115 | 0 | 인증, 암호문 스키마, 장애 검토, 계측, 결제 보상과 CI는 기존 목표의 보완입니다. |

## #116~138 병합 내역

- #116~119에서 결제 선점, 배송지 감사와 모의 운송사 조회를 보강했습니다. #120은 V40의 24개 테이블을 격리 복원합니다.
- #121의 결제 중단 모의 검증과 수동 검토에는 실제 프로세스 강제 종료가 남아 있습니다. #122는 배송지 저장 롤백 시 미사용 키 정리를 추가했습니다.
- #123의 토스·포트원 서버 연결은 명시적으로 활성화합니다. 계약이 필요한 연동 시험은 보류합니다.
- #124~138에서 가맹점 화면에 상품 등록, 수동 재고 조정, 옵션, 주문·취소 조회와 일별 승인 금액을 반영했습니다. 가맹점 화면 P5는 대시보드입니다. SaaS P5의 종료 조건은 배송 흐름으로 판정합니다.

## 검증과 운영 경계

- [#115 병합본 CI #224](https://github.com/Gseobi/commerce-orchestration-backend/actions/runs/50704547531)는 전체 기본 213건과 통합 224건, Python 13건을 통과했습니다. 이후 개별 PR의 결과는 중복 합산하지 않습니다.
- #116은 기존 주문의 결제 선점과 외부 호출 분리입니다. 테넌트 PG 연결 점수에 포함하지 않습니다.
- #117의 내부 배송지 저장·열람 요청 감사는 송장 발급을 포함하지 않습니다. #118의 모의 운송사 조회는 실제 어댑터 및 자동 재출고 실적에서 제외합니다.


- [#89 V36 복원 CI](https://github.com/Gseobi/commerce-orchestration-backend/actions/runs/50208533842)는 #88 기준에 복원 테스트를 추가해 기본 200건과 통합 216건을 통과했습니다. 정책·감사 이력을 포함한 20개 테이블을 대조했습니다. 운영 DB의 복구 시간은 측정하지 않았습니다.

- [#87 CI](https://github.com/Gseobi/commerce-orchestration-backend/actions/runs/50191521698)는 기본 200건과 통합 215건, [#88 CI](https://github.com/Gseobi/commerce-orchestration-backend/actions/runs/50191663914)는 변경 범위 기본 2건과 통합 26건을 통과했습니다. 서로 다른 브랜치의 결과입니다.

- [#78 전체 회귀](https://github.com/Gseobi/commerce-orchestration-backend/actions/runs/49816190190)는 #77에 복원 테스트와 CI 분류를 보강한 브랜치에서 기본 196건, 통합 207건을 통과했습니다. 실패·오류·건너뜀은 0건입니다. 격리 PostgreSQL의 V32 복원 결과이며 운영 장애 복구 시간은 측정하지 않았습니다.

- [#67 CI](https://github.com/Gseobi/commerce-orchestration-backend/actions/runs/49733622604) 391건과 [#68 CI](https://github.com/Gseobi/commerce-orchestration-backend/actions/runs/49733527059) 394건은 각 브랜치 결과이며 공통 테스트를 합산하지 않습니다.
- [#69 전체 CI](https://github.com/Gseobi/commerce-orchestration-backend/actions/runs/49743630816)는 #68 병합본에 테스트와 CI 분류만 추가한 결과입니다. 기본 196건과 PostgreSQL·Kafka 통합 200건이 통과했습니다. 실패·오류·건너뜀은 0건이며 분류 규칙 10건은 별도입니다. 발행 실패 상태는 테스트에서 생성했고, 실제 Kafka를 거쳐 HTTP 테스트 대역이 202를 반환하는 흐름을 확인했습니다.
- Kafka 발행 실패는 DEAD_LETTER에서 권한·버전을 확인하고 재등록합니다. 웹훅 REVIEW는 중복 전송 위험이 있어 수신처 기록을 대조해야 합니다. HTTP 202는 실제 사용자 수신 확인을 뜻하지 않습니다.
- 이전 [V26 보고서](../verification/v26-regression-test-report.md)와 [Docker 후속 검증](../verification/docker-backlog-test-report.md)은 과거 기준점입니다.

<details>
<summary>2026-12-07 브랜치 대조 이력 (당시 기준)</summary>

## 이전 브랜치 대조 기록

2026-12-07 로컬 작업 사본과 원격 브랜치, 병합 이력을 대조했습니다.
`git for-each-ref --no-merged origin/main` 기준 원격 미병합 브랜치는 PR #18의
`codex/dev-admin-tenant-settlement-recovery` 하나였습니다. PR #18의 코드 기준점
`7b7b186`과 `main`(`376f34f`)의 `git merge-tree --write-tree` 비교에 파일 충돌이
없었습니다. 정산 demo와 DLQ의 로컬 브랜치는 원격에 병합된 버전과 파일 트리가
같고, relay/lease 중간 브랜치의 패치도 PR #16의 재작성된 커밋과 일치합니다.

| 작업 | 반영이 확인된 범위 | 재사용하고 이어갈 범위 |
|---|---|---|
| 1A DLQ 조회 | PR #16·#17의 tenant relay/lease, 버전 기반 재등록. PR #18의 내부 WRITE·감사는 리뷰 중. | 기존 LEGACY 조회와 분리된 가맹점 정산 DLQ 조회만 추가. `TENANT`·가맹점·정산 이벤트 유형을 제한하고 재등록에 쓸 버전을 제공. |
| 1B 알림 쓰기·전달 | `4d7383b`, `d126ecf`, `01d4cb6`, `c2b35a6`의 알림 재시도·응답·fixture와 PR #14의 tenant 상태 조회가 `main`에 포함. | LEGACY 재시도 구현과 테스트를 검토 자료로 재사용. tenant 생성 시점, 키, payload, 전달·복구 경계를 설계. |
| 1C IdP·membership·credential | PR #3~#5, #7의 membership, OIDC 및 스토어 READ와 [기존 IdP 후보 비교](saas-hardening-plan.md)가 `main`에 포함. | 기존 token/actor 계약 위에서 provisioning·초대·회수와 credential reference를 구체화. 후보 비교와 Resource Server 구현을 반복하지 않음. |

다른 PC에서만 만든 브랜치, 미커밋 변경, Docker 실행 결과는 이 작업 사본과 GitHub에서
확인할 수 없습니다. 해당 PC의 브랜치명과 HEAD SHA, 미커밋 변경 파일 목록, Docker 테스트
리포트 위치를 확보하면 `main`과 `git cherry` 및 경로별 diff로 비교합니다. 원격에 반영된
패치는 재사용하고, 고유 변경은 대상 작업 번호에 연결한 뒤 병렬 작업의 범위를 확정합니다.
Docker 실행 기록은 검증 근거로 연결하며, 구현 반영 여부는 커밋과 파일 비교로 판단합니다.

</details>
