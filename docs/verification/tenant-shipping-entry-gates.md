# P5 배송 구현 전 검증 기준

> 현재 주문 경계의 지정 클래스는 PR #59 병합 후 main에서 모두 통과했습니다.
> [Docker 후속 검증](docker-backlog-test-report.md)에 클래스별 실제 건수를 기록했습니다.
> 아래 배송 구현·출고 조건의 완료를 의미하지 않습니다.

기준 커밋은 PR #48 병합 직후의 `8b27fe2`입니다. [배송 설계](../productization/tenant-shipping-tracking-contract.md)에
정의한 접수·추적 상태를 구현하기 전에, 현행 주문 경계가 유지되고 출고를 시작할 조건이 갖춰졌는지 검증합니다.
배송 모델, 마이그레이션, 실제 택배사 연동은 이 검증 범위에 포함되지 않습니다.

## 지금 검증 가능한 주문 경계

Java 21, Docker daemon, Gradle 배포본 및 Testcontainers 이미지에 접근할 수 있는 별도
worktree에서 실행합니다. 사전 검증은 PostgreSQL·Kafka를 Testcontainers에서 준비하며, 운영 DB,
외부 택배사 계정과 실제 주소를 사용하지 않습니다.

```bash
git rev-parse HEAD
java -version
docker info
./gradlew --no-daemon --no-parallel clean \
  test --tests '*ModulithArchitectureTest' \
  integrationTest --tests '*OidcApplicationIntegrationTest' \
  --tests '*TenantOrderCommandIntegrationTest' \
  --tests '*TenantPaymentPreparationIntegrationTest' \
  --tests '*TenantPaymentApprovalRequestIntegrationTest'
python3 scripts/test_report.py
```

| 현재 테스트 | 확인할 증거 |
|---|---|
| `ModulithArchitectureTest` | 기존 주문·결제·인증 모듈 의존성 계약이 유지됩니다. |
| `OidcApplicationIntegrationTest` | 가맹점 권한 회수는 다음 요청부터 적용됩니다. 다른 가맹점·LEGACY 주문은 tenant 주문 경로에서 조회·취소할 수 없습니다. |
| `TenantOrderCommandIntegrationTest` | 주문 생성 요청 키는 가맹점 범위에서 중복을 막습니다. 기존 스토어 스냅샷은 보존되며, 결제 시작 이후의 주문 취소는 거부됩니다. |
| `TenantPaymentPreparationIntegrationTest` | 취소와 결제 준비가 경합할 때 한쪽만 성공합니다. 권한 범위 확인이나 하위 저장이 실패하면 관련 상태가 함께 롤백됩니다. |
| `TenantPaymentApprovalRequestIntegrationTest` | 내부 결제 승인 요청이 가맹점·주문·요청 범위에 묶이고 잘못된 범위의 승인 요청이 거부됩니다. 이 경계는 출고 가능 상태나 실제 PG 승인 증거를 제공하지 않습니다. |

커밋 SHA, Java·Docker 버전, 명령과 결과, 테스트 XML·리포트 경로를 남깁니다. 집계 결과 외에도
표에 나온 테스트 클래스 모두에 각각 XML이 생성되고 실제 실행됐는지 확인합니다. 실패·오류·스킵이
남아 있으면 관련 계약의 회귀를 해결한 뒤 다시 실행합니다. 전부 통과하면 위 주문 경계의 기준선으로
기록하고, 아래 출고 조건을 별도로 확인합니다.

## 첫 배송 모델의 진입 조건

| 결정 또는 선행 작업 | 필요한 증거 |
|---|---|
| P0 소유권·인증 | 권한 검증이 끝난 내부 주문 계약에서 가맹점·주문을 연계할 수 있습니다. 활성 가맹점 간 격리와 LEGACY 차단에 대한 현재 테스트를 재실행합니다. |
| P1 출고 대상 | [상품·재고 계약](../productization/tenant-catalog-inventory-contract.md)에 따라 주문 라인, 출고 할당 수량과 저장된 출고 그룹 ID를 확인합니다. 가맹점이 일치해야 하며 출고 할당 수량이 주문 라인 수량을 넘지 않는 것을 구현 테스트로 보여줍니다. P1 런타임 확인 전은 보류입니다. |
| 결제와 출고 관계 | 결제 승인이 기존 주문에 어떻게 기록되는지와 별개로, 조율 계층이 배송 준비 완료를 판정하는 시점과 주체를 승인받습니다. 결제나 취소 경합 이후 배송 접수 가능 상태가 확정되는 계약을 먼저 테스트합니다. |
| 배송지 저장·접근 | 수신 필수 항목, 암호화 키의 제공·교체 책임, 역할별 노출, 만료·삭제 기준을 결정합니다. 설계가 확정되면 합성 주소로 권한 없는 조회와 로그·이벤트 비노출을 검증합니다. |

## 구현 시 추가할 인수 테스트

- **마이그레이션과 소유권**. 빈 DB와 변경 전 DB에 순차 적용해 기존 행의 개수와 상태가 같음을
  확인합니다. 다른 가맹점 주문·소포·주소 연결은 DB 제약에서 거부돼야 합니다.
- **접수와 취소 경합**. 테스트용 adapter에서 접수의 조건부 claim과 접수 전 취소를 경합시킵니다.
  취소가 먼저 확정된 경우 외부 접수 호출은 0건이고, 이미 접수가 시작됐다면 확정 결과를 확인하기 전까지
  상태를 임의 확정하거나 동일 논리 요청을 새로 제출하지 않습니다.
- **추적 이력과 순서**. 완료 뒤에 이동 중 이벤트, 중복 제공자 ID, 순서 판정이 불가능한 동일 시각의
  이벤트를 순서대로 주입합니다. 정규화 상태는 후퇴하지 않고 동일한 후속 알림이 두 번 생성되지 않으며,
  판단 불가능한 이벤트는 재조회 대상으로 남깁니다.
- **실제 연결 전 검증**. 제공자 선택 이후에만 sandbox의 접수 키 유지 기간, 접수·취소 결과 확인,
  추적 순번·이벤트 ID 범위, 타 계정 이벤트 차단을 검증합니다. 이 증거를 갖추기 전에는 운영 발송을 활성화하지 않습니다.
