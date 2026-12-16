# 재고 부족 HTTPS 웹훅

V29는 기존 수신함에 발송 상태를 추가합니다. 기본값은 발송 중지입니다.
활성화하면 해당 가맹점의 기존 READY 건도 발송하므로 먼저 대상과 수량을 확인합니다.
정산 알림의 수신자 설정은 사용하지 않습니다.

## 실행

1. [Kafka 수신](tenant-stock-shortage.md)을 설정하고 V29 적용을 확인합니다.
2. 인스턴스당 하나의 가맹점을 지정합니다. 운영자가 승인한 HTTPS 주소와 그 가맹점 전용 토큰을
   비밀 관리 시스템에서 주입합니다. 요청에 포함된 주소를 사용하지 않습니다.
3. 아래 설정을 적용한 뒤 애플리케이션을 시작합니다. 여러 인스턴스에서 같은 가맹점을 처리할 때는
   반드시 동일한 URL과 인증 구성을 사용합니다.

| 환경 변수 | 값 |
|---|---|
| APP_STOCK_WEBHOOK_ENABLED | true로 켜며 기본값은 false |
| APP_STOCK_WEBHOOK_MERCHANT_ID | 활성 가맹점 ID |
| APP_STOCK_WEBHOOK_URL | 사용자 정보, 쿼리, fragment가 없는 HTTPS URL |
| APP_STOCK_WEBHOOK_TOKEN | Bearer 접두사를 제외한 토큰 |

발송기는 활성 스토어의 수신 건을 최대 20건씩 순차 처리합니다. HTTP 호출 중 DB 잠금을 유지하지 않습니다.
POST 본문에는 movementId, merchantId, storeId, skuId, threshold, availableAfter, occurredAt이 포함됩니다.
수신자는 `Idempotency-Key`의 `stock-{merchantId}-{movementId}`를 기준으로 중복을 차단해야 합니다.
리다이렉트를 따르지 않습니다. 첫 발송 때 URL 해시를 고정하며 주소가 변경되면 이전 RETRY 건은 대기합니다.

## 결과 확인

- 2xx는 ACCEPTED로 기록합니다. 수신 서버가 요청을 수락했다는 의미입니다.
- 429는 미수락을 전제로 30초, 60초 뒤 재시도합니다. 세 번째 실패 시 REVIEW로 보냅니다.
- 나머지 응답, 5초 요청 시간 초과, 작업 점유 만료는 REVIEW로 분류합니다. 자동 재전송하지 않습니다.
- REVIEW는 수신처의 중복 방지 키 기록과 대조합니다. Kafka 재등록으로 웹훅을 재발송할 수 없습니다.

```sql
select i.status, i.failure_code, count(*)
from stock_shortage_notification_inbox i
join inventory_shortage_events e using (movement_id)
where e.merchant_id = :merchantId
group by i.status, i.failure_code;
```

Docker 환경에서 `./gradlew integrationTest --tests '*StockWebhookIntegrationTest'`를 실행합니다.
PostgreSQL을 사용하고 HTTP 클라이언트는 테스트 대역으로 교체합니다. 운영 TLS, 인증, 부하와 실수신 여부는 별도 검증합니다.

## 수동 확인 목록

OIDC READ 권한으로 `GET /api/merchants/1/stock-webhooks/manual-review?afterMovementId=0`을 호출합니다.
REVIEW 건의 이동 ID, 상태, 시도 횟수, 안전한 실패 코드만 100건씩 반환합니다.
마지막 movementId를 다음 요청의 커서로 전달합니다. 이전 이동이 나중에 REVIEW로 바뀔 수 있으므로
새로 고칠 때는 0부터 다시 조회합니다. 알 수 없는 실패 코드는 UNKNOWN입니다.
목록은 읽기 전용입니다. 수신처에서 중복 방지 키를 대조하기 전에는 다시 전송하지 않습니다.

## 확인 완료 기록

수신처의 중복 방지 키와 결과를 대조한 뒤 OIDC WRITE로
`POST /api/merchants/1/stock-webhooks/manual-review/42/acknowledge`를 호출합니다.
42는 목록의 movementId입니다. 204이면 V31에 인증된 담당자와 시각이 한 번만 기록되고
해당 건이 미확인 목록에서 제외됩니다. 중복·타 가맹점·대상이 아닌 건은 409입니다.
원래 REVIEW 상태는 보존합니다. 이 작업은 발송 성공을 보증하거나 재발송하지 않습니다.
