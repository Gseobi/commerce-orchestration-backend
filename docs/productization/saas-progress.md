# SaaS 진척도와 검증 현황

> 아래 점수·검증 표는 PR #55 당시의 이력입니다. 이후 PC의 전체 회귀·V19 업그레이드·복원은
> [V26 검증 보고서](../verification/v26-regression-test-report.md), V14 업그레이드와 최신 main 재실행은
> [Docker 후속 검증](../verification/docker-backlog-test-report.md)에서 확인합니다.
> 로컬 실행 증거가 없다는 과거 표를 현재의 미실행 상태로 해석하지 않습니다.

기준은 PR #55까지 병합된 `main`의 `159ccf3`입니다. [로드맵](README.md)의 32개 목표를
동일하게 세고, 전체 구현 1점, 코드와 테스트가 있는 일부 구현 0.5점, 설계 또는 검증 계획만
있는 항목 0점으로 계산합니다. 단계별 종료 조건 충족과 운영 환경 검증은 별도로 확인합니다.

| 단계 | 구현 점수 | 반영된 로드맵 항목과 다음 완료 조건 |
|---|---:|---|
| P0 제품 기반 | 2.5 / 4 · 62.5% | P0.1 가맹점·스토어 1점. P0.2 OIDC 및 내부 membership·초대 0.5점, P0.3 주문·정산 등 구현된 테넌트 경계 0.5점, P0.4 비밀 참조 0.5점. 실제 IdP·비밀 저장소 연결과 후속 거래의 범위 전파가 남습니다. |
| P1 상품·주문 라인·재고 | 2 / 5 · 40% | P1.1 상품·SKU와 판매 상태 0.5점, P1.2 주문 라인·가격 스냅샷 1점, P1.3 가맹점·스토어·SKU별 잔량 0.5점. 옵션, 이동 원장, 예약·해제, 부족 알림이 남습니다. |
| P2 알림 채널 | 1.5 / 4 · 37.5% | P2.1 전달 포트·템플릿 0.5점, P2.3 수신처 고정 0.5점, P2.4 재시도·운영 확인 0.5점. 첫 실제 채널, 주소 해석, receipt·fallback·quiet-hours가 남습니다. |
| P3 결제 플랫폼 | 2.5 / 6 · 41.7% | P3.1 내부 능력 등록·선택 1점, P3.2 가맹점·환경별 참조 0.5점, P3.3 V22 승인 요청 바인딩 0.5점, P3.5 기존 timeout 확인 대기 기반 0.5점. 실제 PG, 취소·환불, 서명 callback, 확인·대사와 운영 계정 연동이 남습니다. |
| P4 운영 복구 | 0.5 / 4 · 12.5% | P4.4 정산 Outbox lease 회수와 운영자 DLQ 조회·재등록 0.5점. 정책 버전과 자동 환불 안전장치, 다른 worker의 복구 범위가 남습니다. |
| P5 배송 | 0 / 4 · 0% | 배송 계약과 준비 기준이 있습니다. 주문 라인과 출고 가능 수량이 확보된 뒤 배송 레코드·택배사 포트·추적·알림을 이어갑니다. |
| P6 출시 운영 | 0 / 5 · 0% | 로컬 준비 상태 스크립트와 복원 절차가 있습니다. 실제 복원 리허설, 운영 경보·대시보드, abuse/retention, SLO와 사용량 검증이 남습니다. |
| **전체** | **9 / 32 · 28.1%** | 이전 7.5 / 32 대비 **+1.5점**. 로드맵 종료 조건을 모두 충족한 단계는 0 / 7입니다. |

## 검증 증거

| 검증 범위 | 확인 결과 | 기준점 |
|---|---|---|
| 주문 라인·재고 잔량 PR의 기본 테스트 | 두 PR 각 196개 통과 | [PR #54 CI](https://github.com/Gseobi/commerce-orchestration-backend/actions/runs/47995214522), [PR #55 CI](https://github.com/Gseobi/commerce-orchestration-backend/actions/runs/47995258906) |
| 주문 라인·재고 잔량 PR의 PostgreSQL·Kafka 통합 테스트 | 두 PR 각 162개 통과 | [PR #54 CI](https://github.com/Gseobi/commerce-orchestration-backend/actions/runs/47995214522), [PR #55 CI](https://github.com/Gseobi/commerce-orchestration-backend/actions/runs/47995258906) |
| 로컬 Docker 없이 실행한 기본 테스트 | 31 suites, 196 tests 통과 | `361c481`에서의 과거 실행 결과 |
| 로컬 Docker Desktop·Compose·복원 리허설 | 이번 기준점의 실행 증거 미확인 | [로컬 준비 상태와 복원 절차](../operations/local-readiness-and-restore.md) |
| 실제 IdP·PG·알림 채널·택배사와 운영 SLO | 운영 환경 검증 대기 | [제품 완성도 점검](product-readiness-review.md) |

CI의 통합 테스트는 격리된 Testcontainers 환경의 결과입니다. 검증 비율은 위 검증 항목의
통과 여부와 기준 커밋으로 읽고, 구현 점수와 합산하지 않습니다.

## 병합된 준비 작업

- [#49 배송 착수 검증 계획](https://github.com/Gseobi/commerce-orchestration-backend/pull/49)은 배송 단계의 선행 조건과 회귀 테스트 명령을 정리했습니다.
- [#50 내부 상품·SKU](https://github.com/Gseobi/commerce-orchestration-backend/pull/50)는 V23으로 상품·SKU 등록, 가맹점 격리, 가격·판매 상태 변경과 내부 가격 조회를 검증했습니다.
- [#52 CI 변경 범위 검증](https://github.com/Gseobi/commerce-orchestration-backend/pull/52)은 문서 PR 및 병합 후 중복 실행을 생략하고, 코드 변경은 영향 범위에 맞춰 검증합니다. 공통 스키마 변경은 전체 테스트를 실행합니다.

- [#54 주문 라인](https://github.com/Gseobi/commerce-orchestration-backend/pull/54)과 [#55 재고 잔량](https://github.com/Gseobi/commerce-orchestration-backend/pull/55)이 병합되어 내부 가격 스냅샷과 재고 잔량 개설을 제공합니다.

## 재고 예약 변경 반영 후

V26의 예약·확정·해제 이동 이력과 잔량이 P1.3을 1점으로 올립니다. 라인 주문 생성 시 예약과
결제 전 취소 시 해제까지 연결해 P1.4에 0.5점을 반영합니다. 최종 결제 결과가 확정·해제를
호출하는 연결과 부족 임계치 알림은 남습니다. 이 변경이 병합되면 **P1 3 / 5 (60%)**,
**전체 10 / 32 (31.3%)**입니다.

## 다음 작업 순서

| 순서 | 작업 | 확인할 결과 |
|---|---|---|
| 1 | P1 재고 이동·예약 | SKU별 가용량 제한, 일괄 예약 실패의 롤백, 중복 확정·해제 방지를 검증. |
| 2 | P1 주문 생성·취소 연결 | 라인 생성과 예약, 결제 전 취소와 해제를 각각 한 트랜잭션으로 검증. |
| 3 | P1 결제 결과 연결 | 최종 승인에서 예약 확정, 최종 미승인에서 예약 해제, 미확정 결과에서 예약 유지를 검증. |
| 병행 | P0 운영 온보딩, P3 승인 확인, P6 복원 검증 준비 | 실제 IdP·비밀 저장소·PG는 공급자 선택과 운영 접근 권한 확정 후 검증. 복원 리허설은 별도 DB에서 진행. |
| 이후 | P5 배송 | P1 주문 라인과 출고 가능 수량의 계약 확정 후 배송 저장과 트래킹 검증. |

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

## V27 내부 재고 부족 감지

V26 예약·결제 결과 연결 이후 [부족 임계치와 감지 이력](tenant-stock-shortage.md)을 추가했습니다.
가맹점·스토어·SKU별 하향 통과를 이동 ID로 기록하고 재호출·경합·롤백을 검증합니다.
P1.5의 감지 이력은 OIDC READ 권한으로 조회할 수 있습니다. WRITE 권한으로 임계치를 설정·변경·해제할 수 있습니다. 감지 시 Outbox에 READY로 저장합니다. 선택적으로 Kafka로 발행하고 이동별 알림 요청을 저장합니다. V29에서 가맹점별 HTTPS 웹훅을 추가했습니다. 실수신처 검증 전까지 완료 점수를 유지합니다.
위 PR #55 당시의 점수는 과거 기록으로 보존하며 이번 구현을 전체 알림 기능 완료로 세지 않습니다.
