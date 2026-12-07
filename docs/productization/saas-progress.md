# SaaS 진척도와 후속 작업

산정 기준은 PR #32가 병합된 `main`(`6c30180`)과 가맹점 주문 생성 HTTP입니다. V15~V19, 주문 상세 조회 및 생성 요청 키가 포함됩니다.
[제품화 로드맵](README.md)의 P0~P6에 번호가 붙은 32개 항목을 동등하게 셌습니다.
항목 전체 구현은 1점, 목표의 일부가 코드와 테스트에 반영된 경우 0.5점,
설계만 있거나 목표 기능이 없는 경우 0점입니다. 이 점수는 항목 수 기준이며
공수, 출시 확률, 실제 운영 검증 수준을 산정하지 않습니다.

| 단계 | 점수 | 산정 근거와 다음 완료 조건 |
|---|---:|---|
| P0 제품 기반 | 2.5 / 4 (62.5%) | merchant/store·기본 운영 정책 1. OIDC·membership 0.5, 거래 tenant 격리 0.5. credential 참조와 저장 경계 0.5. 실제 IdP·초대·주문 취소 HTTP와 후속 거래 연결·비밀 저장소 연동이 남음. |
| P1 상품·주문 라인·재고 | 0 / 5 | SKU와 가격 snapshot, 주문 라인, 재고 원장·동시 예약·해제, 부족 알림이 남음. 기존 주문 header는 여기에 가산하지 않음. |
| P2 알림 채널 | 1.5 / 4 | 전달 포트·템플릿 키 0.5, 수신처 참조·고정 0.5, retry·운영 확인 0.5. 실제 첫 채널, 템플릿 관리, 수신처 주소 해석, receipt·fallback·quiet-hours가 남음. |
| P3 결제 플랫폼 | 1 / 6 | 가맹점·환경별 credential 참조 0.5, timeout 처리 기반 0.5. 실제 provider 계정·비밀 저장소·승인/취소/환불·signed callback·대사가 남음. |
| P4 운영 복구 | 0.5 / 4 | lease 회수와 운영자 DLQ 조회·재등록 0.5. 다른 worker 경로, 사업자 정책과 자동 환불 안전장치가 남음. |
| P5 배송 | 0 / 4 | 배송 모델, carrier port, 실제 adapter, 상태 전파가 남음. |
| P6 출시 운영 | 0 / 5 | alert/dashboard, restore, abuse/retention, SLO와 출시 기준, usage/비용 검증이 남음. |
| **전체** | **5.5 / 32 (17.2%)** | **완결 단계 0 / 7.** |

기존 hardening 집계 기준으로 **HB1~HB6 2/6 (33.3%)**, **HB3a~e 2/5 (40.0%)**입니다.
V15~V17을 수신처와 credential 항목에, V14의 전달 포트와 V13의 템플릿 키를 알림 항목에 반영했습니다. V18·주문 상세는 기존 부분 완료 항목의 범위를 넓혔습니다. 같은 credential 참조는 P0 저장 경계와 P3 provider별 연결이라는 각 단계의 기준에 따로 반영합니다.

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

## 다음 작업 순서

| 순서 | 작업 | 선행 조건과 확인할 결과 |
|---|---|---|
| 0 | 다른 PC의 고유 변경과 PR #18 확인 | 로컬 전용 커밋·미커밋 파일·Docker 결과를 대조하고 재사용할 패치를 작업별로 지정. PR #18 병합 후 작업 브랜치는 최신 main에서 분기. |
| 1A | 운영자 DLQ 조회 | 가맹점 READ membership을 확인하고 실패 건의 ID·버전·실패 코드만 노출. 타 가맹점과 legacy 레코드 차단. |
| 1B | tenant 알림 쓰기·전달 설계 | 1A와 병행. 알림을 만드는 상태 전이, 중복 방지 키, payload/개인정보 경계, 기존 retry 재사용을 결정. |
| 1C | IdP·membership·credential 경계 설계 | 1A·1B와 병행. 기존 OIDC 계약 기준으로 계정 연결·초대·회수와 secret reference를 설계. 실제 계정 생성과 provider 선택은 별도 결정. |
| 2 | 운영자 DLQ 조회·재등록 HTTP | OIDC에서 조회 버전과 내부 WRITE·감사 서비스를 연결. VIEWER·타 가맹점·권한 회수 거부 및 중복 응답을 통합 테스트로 검증. |
| 3A | tenant 알림 intent | 새 정산 요청과 알림 intent의 원자적 저장, 중복·롤백·소유권 검증을 구현. |
| 3B | tenant 알림 전달 worker | 선점·lease·retry·결과 미확정 처리를 구현하고 테스트용 어댑터로 검증. 실제 채널·수신처 연동은 후속 범위. |
| 3C | 거래 API 공개 검증 | 주문 상세와 요청 키 기반 주문 생성을 공개. 다음은 결제 전 취소의 WRITE 경계와 계속되는 거래의 owner 전파를 검증. |
| 4 | 상품 및 재고 | P0 경계 검증 후 catalog/SKU → 주문 라인과 가격 snapshot → 예약·해제·부족 알림 순서. |
| 5 | 실제 알림 채널과 PG | 알림 채널 후보와 PG 계약 검토는 병행 가능. PG는 intent/confirmation → callback → 취소·환불·대사 순으로 검증. |
| 6 | 운영 복구 정책·배송·출시 운영 | PG와 채널 실패 정책을 확정한 뒤 정책 snapshot과 operator queue를 확장. 배송 포함 여부 확정 후 carrier 작업. 복원·관측·부하 기준 확인 후 출시 판단. |

## 1A·1B·1C 실행에 사용한 요청

> PR #18의 병합 상태와 다른 PC 작업 대조 결과를 먼저 확인해줘.
> 최신 `main`에서 `docs/productization/saas-progress.md`의 1A, 1B, 1C를 병렬 에이전트로 진행해줘. 1A는 읽기 경계 구현·테스트·PR,
> 1B는 tenant 알림 쓰기·전달 설계, 1C는 IdP·membership·credential 설계를 맡겨줘.
> 작업마다 별도 브랜치나 worktree를 사용하고 접근 권한·설정·DB migration을
> 함께 수정해야 하면 먼저 변경 범위를 조율해줘.
> 구현된 범위, 검증 결과, 후속 PR의 선행 조건을 주 작업에서 종합해줘.
