# HB3b Tenant Order Commands / 내부 주문 생성·취소

- 기준: `fda2d99` (HB3a), 2026-11-08
- 최초 범위: Java 내부 계약과 V10. 현재 OIDC HTTP 계약은 아래 생성·취소 절을 참고합니다.

## Contract

- `TenantOrderCommands.create(merchantId, command)`: 양수 owner/store, 고객 식별자, 양수 금액 및 통화 코드 형식 필수.
  `numeric(18,2)`에 맞지 않는 금액을 반올림하지 않습니다. 통화 코드 형식만 검사하며 PG 지원 통화나 가격 정책 검증은 아닙니다.
- `merchant::api`의 `OrderStoreAccess`가 한 SQL에서 같은 owner의 활성 사업자와 활성 스토어를 확인합니다.
  없음/다른 owner/비활성은 모두 `STORE_NOT_FOUND`. `FOR SHARE`로 두 행을 호출자의 쓰기 트랜잭션 종료까지 보호합니다.
  주문 모듈은 merchant repository/entity를 참조하지 않습니다.
- 주문은 `TENANT / CREATED`로 저장합니다. 스토어 ID·timezone·recovery policy는 생성 당시 값이며 변경하지 않습니다.
  현재 유효 정책은 `MANUAL_REVIEW`뿐입니다. 스냅샷 저장은 복구 실행을 의미하지 않습니다.
- `cancelCreated(merchantId, orderId)`는 `TENANT + owner + order + snapshot + CREATED` 조건의 원자적 갱신입니다.
  소유 주문이 이미 `CANCELLED`면 추가 변경 없이 반환합니다. 다른 상태는 `INVALID_ORDER_STATE`,
  foreign/legacy/missing은 `ORDER_NOT_FOUND`. 결제 시작 이후의 취소/환불은 처리하지 않습니다.
- 반환값은 HB3a의 고객정보 없는 `TenantOrderView`입니다. 내부 caller는 신뢰된 identity와 WRITE 권한을 먼저 검증해야 합니다.
  포트 자체는 membership 검사나 동시 revoke 보장을 하지 않습니다. OIDC 요청의 권한은 HTTP 진입점에서 확인합니다.

## Migration And Review

| 검토한 위험 | 반영한 보완 |
|---|---|
| 상태 검증 직후 store 또는 merchant 비활성화 | 같은 DB 트랜잭션에서 두 행을 잠그고 INSERT. 두 잠금과 롤백을 별도 DB 연결로 검증 |
| 다른 owner의 store 참조 또는 정책 위변조 | `(merchant_id, store_id)` 복합 FK, LEGACY/TENANT 스냅샷 제약, UPDATE 불변 트리거 |
| 과거 V9 TENANT 데이터의 스냅샷을 알 수 없음 | V10 CHECK는 `NOT VALID`. 기존 내용 그대로 유지, 새 쓰기에 강제. snapshot 없는 기존 주문에 취소 상태 전이를 적용하지 않음 |
| 신규 제약이 HB2 검증을 가릴 위험 | V8→V9 업그레이드는 정확히 V9에서 검증하고, V9→V10 보존 테스트를 별도 추가. 신규 TENANT fixture에는 snapshot을 명시 |
| 주문 재호출/동시 처리 | 취소는 원자적 상태 조건과 no-op replay. 생성은 idempotent하지 않아 자동 재호출 금지; HTTP 공개 전 요청 키와 replay 정책 필요 |

V10은 기존 migration을 수정하거나 임의 backfill/삭제를 하지 않습니다. legacy 주문에는 세 컬럼 모두 NULL입니다.
기존 snapshot 없는 TENANT 행이 있다면 추후 승인된 정합성 정책 없이는 CHECK를 `VALIDATE`할 수 없습니다.
복합 FK 때문에 주문이 참조하는 스토어의 물리 삭제·소유자 변경이 제한됩니다.
대형 DB의 DDL lock·index 비용과 잠금 경합은 배포 전에 별도로 검증해야 합니다.

## Next Gates

- HB3c: 결제/정산/알림/audit/step owner 전파. 외부 효과 이전에 owner와 상태를 원자적으로 확인하는 계약 필요.
  [HB3c-1](tenant-payment-preparation.md)에서 취소와 경쟁하는 조건부 claim과 내부 READY 기록을 추가했습니다.
  외부 결제 호출은 아직 연결하지 않습니다.
- HB3d/e: event/worker/recovery 및 인증 HTTP 연결. 생성 요청 중복 방지, membership 변경 경쟁, 전체 tenant negative test.
- 실제 IdP/PG/알림 연결 및 운영 배포는 이번 범위가 아닙니다.

## V19 내부 생성 요청 멱등성

`TenantOrderCommands.createIdempotently`의 호출자는 기존 WRITE 권한 확인을 마친 뒤
같은 논리 요청에 같은 UUID를 전달합니다. 주문 행에 `creation_request_id`를 기록하며,
가맹점·요청 ID의 tenant 전용 유니크 인덱스가 중복 생성을 막습니다.
요청을 새로 받으면 기존 활성 스토어 잠금과 스냅샷 저장을 적용합니다.

이미 처리한 요청은 스토어·고객 식별자·금액·통화를 기존 입력과 비교합니다.
같은 입력이면 최초 주문의 현재 상태를 반환하고, 다른 입력이면
`ORDER_CREATION_REQUEST_CONFLICT`입니다. 금액은 숫자 값으로 비교하며, 재호출은 기존
스토어를 다시 잠그거나 주문·outbox를 추가하지 않습니다. 권한 재검증은 호출자의 책임입니다.

동시 요청에서 유니크 인덱스의 패배 요청은 기본 PostgreSQL `READ COMMITTED`에서
다음 조회로 기존 주문을 확인합니다. 생성이 롤백되면 주문과 키가 함께 사라집니다.
기존 키 없는 주문, legacy 주문과 내부 `create`는 유지합니다. 생성 HTTP는 아래 계약을 사용합니다.

## OIDC 주문 생성

`POST /api/merchants/{merchantId}/orders`는 검증된 access token과 활성 가맹점의
WRITE membership을 요구합니다. 가맹점 범위는 경로와 권한 확인 결과에서 가져옵니다.
`Idempotency-Key` 헤더에는 요청마다 정규 UUID 하나를 넣고, 재호출에는 같은 값을 사용합니다.

```http
POST /api/merchants/1/orders
Content-Type: application/json
Idempotency-Key: 4a255ba5-8641-47c8-b37e-d2111c1a8ab3

{"storeId":2,"customerId":"fixture","totalAmount":10.25,"currency":"KRW"}
```

최초 요청과 같은 내용의 재호출 모두 `200`이며 주문의 현재 헤더를 반환합니다.
같은 키로 입력이 바뀌면 `409 ORDER_CREATION_REQUEST_CONFLICT`입니다.
입력 오류는 `400`, 토큰 오류는 `401`, 권한 부족은 `403`, 신규 생성에서 사용할 수 없는
스토어는 `404 STORE_NOT_FOUND`입니다. 주문 생성의 범위는 주문 헤더 기록까지입니다.


## OIDC 결제 전 주문 취소

`POST /api/merchants/{merchantId}/orders/{orderId}/cancel`은 검증된 OIDC access token과
활성 가맹점의 WRITE membership을 요구합니다. 인증된 actor와 경로의 가맹점·주문
ID로 범위를 결정합니다. 요청 본문과 멱등 키는 필요 없습니다.

| 조건 | 응답 |
|---|---|
| 스토어 스냅샷이 있는 CREATED 주문 | 200, 상태가 CANCELLED인 주문 헤더 |
| 자기 가맹점의 이미 취소된 주문 | 200, 기존 CANCELLED 주문 헤더. 추가 갱신 없음 |
| 입력 ID 오류 | 400 BAD_REQUEST |
| 결제 대기 등 취소 불가 상태 | 400 INVALID_ORDER_STATE |
| 인증 누락·오류, WRITE 권한 부족·회수 | 각각 401 UNAUTHORIZED, 403 FORBIDDEN |
| 승인된 가맹점 범위에 없는 주문, 타 가맹점 주문 또는 LEGACY 주문 | 동일한 404 ORDER_NOT_FOUND |

결제 선점과 취소는 동일 주문의 CREATED 상태를 조건으로 갱신합니다. 먼저 성공한
갱신이 상태를 결정합니다. 이 요청은 PG를 호출하거나 환불, 정산, Outbox 발행을
수행하지 않습니다. [OpenAPI](../openapi/openapi.yaml)를 참고합니다.
