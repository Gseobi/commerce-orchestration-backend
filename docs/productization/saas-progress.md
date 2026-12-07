# SaaS 진척도와 후속 작업

기준점은 PR #17이 병합된 `main`과 이 PR의 내부 운영자 DLQ 재등록입니다.
[제품화 로드맵](README.md)의 P0~P6에 번호가 붙은 32개 항목을 동등하게 셌습니다.
항목 전체 구현은 1점, 목표의 일부가 코드와 테스트에 반영된 경우 0.5점,
설계만 있거나 목표 기능이 없는 경우 0점입니다. 이 점수는 항목 수 기준이며
공수, 출시 확률, 실제 운영 검증 수준을 산정하지 않습니다.

| 단계 | 점수 | 산정 근거와 다음 완료 조건 |
|---|---:|---|
| P0 제품 기반 | 2 / 4 (50%) | merchant/store·기본 운영 정책 1. OIDC·membership 0.5, 거래 tenant 격리 0.5. 실제 IdP·membership 수명주기, 거래 HTTP와 tenant 알림, credential reference가 남음. |
| P1 상품·주문 라인·재고 | 0 / 5 | SKU와 가격 snapshot, 주문 라인, 재고 원장·동시 예약·해제, 부족 알림이 남음. 기존 주문 header는 여기에 가산하지 않음. |
| P2 알림 채널 | 0.5 / 4 | 기존 delivery retry 기반 0.5. 실제 첫 채널, template/recipient, receipt·fallback·quiet-hours가 남음. |
| P3 결제 플랫폼 | 0.5 / 6 | mock timeout unknown/confirmation 기반 0.5. 실제 provider 계약·credential, 승인/취소/환불, signed callback, 대사가 남음. |
| P4 운영 복구 | 0.5 / 4 | lease 회수와 내부 운영자 DLQ 재등록 0.5. 운영자 조회/HTTP, 다른 worker 경로, 사업자 정책과 자동 환불 안전장치가 남음. |
| P5 배송 | 0 / 4 | 배송 모델, carrier port, 실제 adapter, 상태 전파가 남음. |
| P6 출시 운영 | 0 / 5 | alert/dashboard, restore, abuse/retention, SLO와 출시 기준, usage/비용 검증이 남음. |
| **전체** | **3.5 / 32 (10.9%)** | **완결 단계 0 / 7.** |

기존 hardening 집계 기준으로 **HB1~HB6 2/6 (33.3%)**, **HB3a~e 2/5 (40.0%)**입니다.
이번 PR은 정산 DLQ의 내부 운영자 권한·감사 경계를 채웠습니다. P0 거래 격리와
P4 복구 항목 모두 여전히 부분 완료이므로, 0.5점 단위에서는 전체 점수가 유지됩니다.

## 다음 작업 순서

| 순서 | 작업 | 선행 조건과 확인할 결과 |
|---|---|---|
| 1A | 운영자 DLQ 조회 | 가맹점 READ membership을 확인하고 실패 건의 ID·버전·실패 코드만 노출. 타 가맹점과 legacy 레코드 차단. |
| 1B | tenant 알림 쓰기·전달 설계 | 1A와 병행. 알림을 만드는 상태 전이, 중복 방지 키, payload/개인정보 경계, 기존 retry 재사용을 결정. |
| 1C | IdP·membership·credential 경계 설계 | 1A·1B와 병행. 기존 OIDC 계약 기준으로 계정 연결·초대·회수와 secret reference를 설계. 실제 계정 생성과 provider 선택은 별도 결정. |
| 2 | 운영자 DLQ 재등록 HTTP | 1A에서 제공한 버전과 이번 내부 WRITE·감사 서비스를 연결. OIDC mode, VIEWER·타 가맹점·revoke 거부, 중복/경합 응답 계약 검증. |
| 3 | tenant 알림과 거래 API 공개 검증 | 1B·1C 결과를 반영해 owner 전파, 의도한 write 경로, 실패·재시도·감사, legacy 차단을 검증. P0 종료 조건을 재평가. |
| 4 | 상품 및 재고 | P0 경계 검증 후 catalog/SKU → 주문 라인과 가격 snapshot → 예약·해제·부족 알림 순서. |
| 5 | 실제 알림 채널과 PG | 알림 채널 후보와 PG 계약 검토는 병행 가능. PG는 intent/confirmation → callback → 취소·환불·대사 순으로 검증. |
| 6 | 운영 복구 정책·배송·출시 운영 | PG와 채널 실패 정책을 확정한 뒤 정책 snapshot과 operator queue를 확장. 배송 포함 여부 확정 후 carrier 작업. 복원·관측·부하 기준 확인 후 출시 판단. |

## 다음 프롬프트에 사용할 요청

> 최신 `main`과 [SaaS 진척도](docs/productization/saas-progress.md)를 확인하고
> 1A, 1B, 1C를 병렬 에이전트로 진행해줘. 1A는 읽기 경계 구현·테스트·PR,
> 1B는 tenant 알림 쓰기·전달 설계, 1C는 IdP·membership·credential 설계를 맡겨줘.
> 작업마다 별도 브랜치나 worktree를 사용하고 접근 권한·설정·DB migration을
> 함께 수정해야 하면 먼저 변경 범위를 조율해줘.
> 구현된 범위, 검증 결과, 후속 PR의 선행 조건을 주 작업에서 종합해줘.
