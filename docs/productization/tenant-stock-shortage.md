# P1 재고 부족 임계치와 감지 이력

## 계약과 범위

가맹점·스토어·SKU별 가용 재고(`on_hand - reserved`) 임계치를 OIDC HTTP 또는 내부 API로 설정합니다.
호출자가 가맹점 권한을 먼저 확인해야 합니다. 활성 스토어와 등록된 재고에만 설정하며,
0 이상의 long 값을 허용합니다. 설정이 없는 재고는 감지하지 않습니다.
설정/변경 자체는 과거 또는 현재 부족을 소급 감지하지 않고, 제거하면 이후 감지만 중단합니다.
기존 감지 이력은 보존합니다.

예약으로 가용 재고가 `before > threshold && after <= threshold`를 만족하면
예약 이동 ID를 키로 임계치와 전후 가용량을 같은 트랜잭션에 저장합니다.
이미 임계치 이하인 상태의 추가 예약, 같은 예약 재호출, commit은 새 감지를 만들지 않습니다.
release로 가용량이 회복된 뒤 다시 임계치를 하향 통과하면 새 예약 이동으로 감지합니다.
다중 SKU 예약 실패나 호출자 트랜잭션 롤백은 감지 이력까지 함께 되돌립니다.

## 동시성과 경계 결정

기존 재고 조건부 UPDATE와 SKU 정렬 잠금 순서는 유지합니다. 임계치 설정·제거는 같은 재고
행을 FOR UPDATE로 잠가 예약과 순서를 정합니다. 예약은 재고 갱신 후 현재 임계치를 읽으므로
설정과 예약이 경합해도 한 순서로 평가됩니다. 재고 잠금 순서를 유지하며 트랜잭션 안에서 외부 채널을 호출하지 않습니다.

V27은 기존 잔량/예약/이동을 변경하지 않는 두 테이블과 scoped FK/검사를 추가합니다.
감지는 이동당 한 건이며 append-only입니다. 조회는 가맹점·스토어·SKU 범위와 이동 ID 커서를
사용하고 한 번에 최대 100건을 반환합니다. 이력은 당시 임계치의 snapshot입니다.
부족 해소 알림, 수동 재고 보정은 후속 범위입니다.

## 검증 기준

- 경계값·0 임계치·미설정/변경/제거와 입력 검증
- 재호출 중복 방지, release 후 재통과, commit에서 가용량 유지
- 두 트랜잭션의 경합에서 하향 통과 감지 한 건
- 다중 SKU 실패와 감지 저장 실패의 전체 롤백
- 타 가맹점 설정/조회/FK 차단, append-only, bounded cursor
- V26→V27 기존 재고·이동 보존 및 임계치/감지 소급 생성 없음

실제 검증 건수와 Docker 결과: [V27 검증 보고서](../verification/tenant-stock-shortage-test-report.md).

## 가맹점 부족 이력 조회

OIDC 모드에서 해당 가맹점의 활성 READ 멤버십으로 호출합니다.

`GET /api/merchants/1/stores/2/skus/3/shortages?afterMovementId=0&limit=50`

응답의 `data` 배열은 이동 ID 오름차순입니다. 마지막 `movementId`를 다음 요청의
`afterMovementId`로 전달하면 해당 행을 제외한 다음 이력을 받습니다. 기본 50건이며
1~100건까지 요청할 수 있습니다. 해당 SKU 이력이 없으면 빈 배열입니다.
권한이 없으면 403, 권한 확인 후 다른 가맹점 또는 비활성 스토어는 404입니다.
현재 부족 여부는 이력만으로 판단할 수 없습니다. 재고 회복은 이 목록에 기록되지 않습니다.

검증은 Docker 실행 후 `./gradlew integrationTest --tests '*OidcApplicationIntegrationTest' --tests '*TenantStockShortageIntegrationTest'`로 진행합니다.

## 가맹점 임계치 관리

OIDC 모드에서 `/api/merchants/1/stores/2/skus/3/shortage-threshold`를 사용합니다.

| 요청 | 권한 | 결과 |
|---|---|---|
| GET | READ | 200과 `data.threshold`를 반환합니다. 미설정이면 404입니다. |
| PUT | WRITE | 등록된 재고의 임계치를 설정하거나 변경하고 200을 반환합니다. 재고가 없으면 404입니다. |
| DELETE | WRITE | 이후 감지만 중단하며 반복 호출해도 204입니다. |

PUT 본문은 `application/json`으로 `{"threshold":5}`처럼 전달합니다. 1,024바이트 이내에서
0부터 9223372036854775807까지 정수 하나만 허용합니다. 0은 품절 시점 감지에 사용합니다.
예를 들어 가용량 7개에서 2개를 예약하면 임계치 5를 통과해 이력이 한 건 생깁니다.
이후 설정을 해제해도 해당 이력은 남습니다. 타 가맹점 접근은 403, 권한 확인 후
비활성 또는 다른 가맹점 소속 스토어는 404입니다.

## 부족 감지와 Outbox 저장

`inventory`는 감지 이력 INSERT가 반환한 행에 대해서만 `outbox::api`를 호출합니다.
예약, 이동, 감지 이력, Outbox 저장은 하나의 트랜잭션입니다. 어느 단계든 실패하면 모두 롤백합니다.
기존 이력을 소급 등록하지 않습니다.

- 소유 범위는 `TENANT`, 유형은 `TENANT_STOCK_SHORTAGE`, 토픽은 `commerce.tenant.stock.shortage`입니다.
- JSON에는 merchantId, storeId, orderId, skuId, movementId, threshold, availableBefore, availableAfter를 저장합니다.
- 한 주문의 여러 SKU가 동시에 부족해질 수 있어 후속 소비자는 movementId로 중복을 판별해야 합니다.

## Kafka 발행과 알림 요청 수신

수신 이후 [재고 부족 웹훅](stock-webhook.md)을 선택적으로 활성화할 수 있습니다.

1. V28 마이그레이션을 적용하고 Kafka에 `commerce.tenant.stock.shortage` 토픽을 준비합니다.
2. `KAFKA_BOOTSTRAP_SERVERS`와 `APP_TENANT_STOCK_SHORTAGE_ENABLED=true`를 설정하고 애플리케이션을 기동합니다.
   기본값은 false입니다. 비활성 상태에서 쌓인 READY 건도 활성화하면 발행합니다.
3. 가용량 7, 임계치 5인 SKU에 2개 예약을 생성합니다. 위 이력 API에서 movementId를 확인합니다.
4. Outbox의 PUBLISHED는 브로커 응답을 받은 상태입니다. 아래 조회로 해당 이동의 수신 여부를 별도로 확인합니다.

```sql
select o.id, o.status, o.retry_count, o.failure_code, i.received_at
from outbox_events o
left join stock_shortage_notification_inbox i
    on i.movement_id::text = (o.payload::jsonb ->> 'movementId')
where o.ownership_mode = 'TENANT' and o.merchant_id = :merchantId
  and o.topic = 'commerce.tenant.stock.shortage' and o.event_type = 'TENANT_STOCK_SHORTAGE'
  and o.payload::jsonb ->> 'movementId' = cast(:movementId as text);
```

정산과 재고는 같은 작업 점유·재시도 코드를 사용하며 토픽과 이벤트 유형을 분리합니다.
`APP_TENANT_STOCK_SHORTAGE_LEASE` 기본값은 90s입니다. 만료된 작업은 다시 가져올 수 있으며
이전 작업자의 완료 처리는 버전으로 차단합니다. 발행 실패는 app.outbox 설정에 따라
RETRY_WAIT를 거쳐 한도 도달 시 DB의 DEAD_LETTER로 전환합니다. 정산 재처리 API에서는 처리하지 않습니다.

Kafka 발행은 중복될 수 있습니다. infrastructure가 notification::api를 통해 전달하고,
소비자 그룹 `commerce-tenant-stock-shortage`는 가맹점·스토어·주문·SKU·이동 ID와 수량이
불변 감지 이력에 일치하는 요청만 저장합니다. V28 테이블은 이동 ID를 기본키와 외래키로 사용해
중복 수신을 흡수합니다. 원본과 다른 메시지는 저장 없이 건너뜁니다.
외부 채널 발송은 별도로 설정합니다.

Docker 검증 명령은 `./gradlew integrationTest --tests '*TenantStockDeliveryIntegrationTest' --tests '*TenantSettlementLeaseIntegrationTest' --tests '*TenantStockShortageIntegrationTest'`입니다.

## Kafka 발행 실패 복구

OIDC READ로 `GET /api/merchants/1/stock-shortage-dead-letters?afterOutboxId=0`을 호출합니다.
가맹점의 재고 발행 실패만 ID 순으로 최대 100건 반환합니다. 마지막 outboxId로 다음 페이지를 조회합니다.
브로커 장애를 해소한 뒤 WRITE 권한으로 목록의 ID와 버전을 사용합니다.

`POST /api/merchants/1/stock-shortage-dead-letters/42/requeue?expectedVersion=3`

204는 READY 재등록과 감사 기록의 커밋을 의미합니다. 발행기가 활성화되어야 처리됩니다.
409이면 현재 목록을 다시 조회합니다. 이미 처리된 건, 정산 건, 타 가맹점 건은 재등록할 수 없습니다.
웹훅 발송 결과가 불확실한 경우 이 경로로 재발송할 수 없습니다.

## 현재 가용량 조회

OIDC READ로 `GET /api/merchants/1/stores/2/skus/3/availability`를 호출합니다.
같은 조회에서 실재고(onHand), 예약량(reserved), 가용량(available), 임계치(threshold)를 읽습니다.
가용량이 임계치 이하이면 shortage가 true입니다. 임계치 미설정은 null과 false, 재고 미등록은 404입니다.
취소로 가용량이 회복되면 과거 감지 이력은 유지되고 현재 부족 여부만 바뀝니다.
