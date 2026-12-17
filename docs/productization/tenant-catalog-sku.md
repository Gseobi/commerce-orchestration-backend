# P1 가맹점 상품·SKU 기반 V23

V23은 [P1 설계](tenant-catalog-inventory-contract.md)의 첫 번째 구현입니다. 상품과 SKU를
가맹점에 귀속하고 SKU 코드, 가격, 통화, 판매 상태를 기록합니다. 상품명과 SKU 코드는
등록할 때 지정합니다. 가격 스냅샷은 [V24 내부 주문 라인](tenant-order-line-snapshots.md)에서 사용합니다.

| 내부 계약 | 동작 |
|---|---|
| `TenantCatalogApplication.registerProduct` | 활성 가맹점에 상품명을 등록하고 상품 ID를 반환합니다. |
| `TenantCatalogApplication.registerSku` | 같은 가맹점의 상품에 대문자·숫자·하이픈 1~64자 코드와 가격을 연결합니다. 가맹점 내 동일 코드는 유니크 제약으로 거부합니다. |
| `TenantCatalogApplication.updateSkuOffer` | 가맹점과 SKU가 일치하는 행의 가격·통화·판매 상태를 갱신합니다. SKU 코드와 상품 연결은 등록 값을 유지합니다. |
| `CatalogOrderRead.lockSellableSku` | 쓰기 트랜잭션에서 판매 가능한 SKU를 잠그고 상품명·가격·통화 스냅샷을 반환합니다. 호출 트랜잭션이 끝날 때까지 갱신을 기다리게 합니다. |

호출자는 자신의 유스케이스에서 가맹점 범위를 승인합니다. 카탈로그는 `merchant::api`를 통해
활성 가맹점 행을 공유 잠금하고, 상품·SKU SQL은 카탈로그에 둡니다. 복합 FK가 SKU 등록에서
가맹점과 상품 소유권을 확인합니다. 가격은 반올림 없이 양수 `numeric(18,2)`에 맞춰 검증합니다.
통화 형식은 대문자 세 글자이며 PG의 실제 지원 여부는 이후 결제 정책에서 확인합니다.

V23은 기존 주문·상품 데이터의 추정 backfill과 공개 HTTP를 포함하지 않습니다. 옵션·재고 잔량·예약은 후속 단위입니다.

## 검증 절차

`TenantCatalogSkuIntegrationTest`가 가맹점별 코드 재사용, 가맹점 내 중복 등록, 외부 상품
복합 FK, 외부 SKU 접근, 정지 가맹점, 금액·통화 검증, 비활성 SKU와 읽기 잠금을 확인합니다.
두 DB 연결을 사용하는 잠금 시나리오는 판매 스냅샷의 호출 트랜잭션이 열린 동안 갱신이
대기하고, 호출 완료 후 가격 변경이 반영되는지를 확인합니다.

## V35 판매 조건 변경

OIDC READ로 `GET /api/merchants/{merchantId}/catalog/skus/{skuId}/offer`를 호출합니다.
운영자는 조회한 version을 포함해 같은 경로에 WRITE 권한으로 PUT 요청을 보냅니다.

```json
{"unitPrice":15.25,"currency":"USD","sellable":false,"version":0}
```

기존 SKU와 신규 SKU의 초기 버전은 0입니다. 가맹점·SKU·버전이 일치할 때만 한 SQL로
판매 조건을 교체하고 버전을 1 증가시킵니다. 204 응답 후 다시 조회합니다. 409 또는 응답 유실 시
최신 값과 입력값을 대조하고 변경 의사를 다시 확인합니다. 버전만 바꾼 자동 재시도는 금지합니다.
다른 가맹점 SKU와 없는 SKU는 모두 400입니다. 기존 주문의 가격 스냅샷은 바꾸지 않습니다.
