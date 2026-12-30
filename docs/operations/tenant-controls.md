# 가맹점 주문 접수와 이벤트 운영

기본값은 시간과 건수 제한이 없습니다. 아래 설정은 가맹점 42의 월·화요일 주문만 매장 현지 시각 09시부터 18시 직전까지 허용하며 모든 매장 합계로 하루 100건까지 접수합니다.

```properties
app.order-hours.merchants[42].days=MONDAY,TUESDAY
app.order-hours.merchants[42].opens=09:00
app.order-hours.merchants[42].closes=18:00
app.order-hours.merchants[42].holidays=2026-12-29,2026-12-31
app.order-quota.merchants[42]=100
```

- 야간 영업은 시작 요일에 귀속하며 시작일이나 현재 날짜가 휴일이면 거부합니다. 폐점 시 ORDER_ACCEPTANCE_CLOSED, 건수 초과 시 ORDER_DAILY_LIMIT로 새 주문 트랜잭션을 롤백합니다. 기존 성공 요청의 동일 입력 재조회는 제한을 다시 적용하지 않습니다.
- 한도는 DB 세션의 달력 날짜와 기존 orders.created_at을 사용합니다. 모든 쓰기 인스턴스의 DB 시간대와 설정을 동일하게 유지하세요. 취소된 주문도 포함합니다. 한도 0은 신규 접수를 중지합니다. READ COMMITTED에서 음수 가맹점 ID를 PostgreSQL 트랜잭션 자문 잠금 키로 사용합니다. 직접 SQL 쓰기는 이 보호를 우회하므로 운영 주문은 내부 명령 경로로만 생성합니다.
- 정산과 재고 부족 발행은 재시도 때도 원본 행과 JSON의 merchantId·orderId를 대조합니다. INVALID_EVENT_SCOPE는 발행 없이 격리합니다. 원본과 소유권을 대조하기 전에 재등록하지 마세요.
- 결제 재확인 알림은 내부 합성 시험에만 사용합니다. PostgreSQL에 가맹점과 이벤트 ID별 서명 대상의 해시를 저장합니다. 300초간 1,024건 한도이며 재시작 후에도 같은 ID는 다시 처리하지 않습니다. 이력 삭제 정책과 실제 PG·HTTP 수신 및 승인 반영은 제외합니다.

## 운영 API와 화면

- OIDC READ는 `GET /api/merchants/{merchantId}/order-hours`로 현재 버전을 읽습니다. 초기 버전 0은 설정값을 따릅니다. WRITE는 같은 주소에 GET의 data 객체를 수정해 PUT합니다. 저장 이후 DB 이력이 설정값보다 우선합니다. 409가 발생하면 다시 읽고 변경 내용을 대조하세요. 비활성화하면 시간 제한이 해제됩니다.
- `cd frontend && npm ci && npm run dev` 실행 후 영업시간 편집기에서 요일·시간·휴일을 수정합니다. 데모는 서버에 저장하지 않습니다.
- OIDC READ로 `GET /api/merchants/{merchantId}/usage`를 조회합니다. DB 당일 생성 주문 수와 Outbox 행 수, 페이로드 바이트를 반환합니다. 취소 주문도 포함하며 재시도 횟수는 별도로 세지 않습니다. 두 건수에 각각 `app.usage.krw-per-order`, `app.usage.krw-per-event` 단가를 곱해 합산합니다. 두 단가 모두 0이면 추정값은 null입니다. 실제 인프라 청구액은 별도입니다.
- 정산·재고 부족 Kafka 입력은 중복 필드와 문자열 ID를 거부합니다. 배송 WRITE 작업은 내부에서 PREPARED → IN_TRANSIT → DELIVERED 순으로 전이하며 각 단계에 고객·가맹점 알림 요청을 함께 저장합니다. 운송사 조회와 외부 발송은 수행하지 않습니다.

## 주문 지표와 목표 후보

[수집 설정](../../ops/observability/README.md)을 사용합니다. 신규 주문 명령 세 경로의 호출부터 외부 트랜잭션 종료까지 측정합니다. 재조회도 한 번으로 세며 영업 정책 거부와 기타 롤백, 결과 불명은 실패에 포함합니다. 주문 취소와 인증 단계에서 거부된 요청은 제외합니다. 가맹점 식별자를 지표에 넣지 않습니다.

| 인스턴스별 5분 지표 | 분모 | 목표 후보 |
|---|---|---|
| commerce:order_commit_ratio:rate5m | 전체 명령 | 커밋 99% 이상 |
| commerce:order_within_second_ratio:rate5m | 커밋된 명령 | 1초 이내 95% 이상 |

분모가 0이면 판정을 보류합니다. 미달 시 정책 거부, DB 연결 대기, 롤백 원인을 대조합니다. 실제 운영 분포와 거래량을 확인하기 전에는 호출 경보나 출시 차단에 사용하지 않습니다.

## 재현

- Docker에서 `./gradlew test integrationTest`로 주문 한도 경쟁·재조회, 정산 격리 및 지표 수집을 확인합니다.
- `python3 ops/observability/smoke.py`로 합성 입력의 비율과 무요청 구간을 검사합니다.
