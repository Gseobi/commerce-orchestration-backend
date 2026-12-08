# P1 가맹점 재고 예약과 이동 이력

V26은 [재고 잔량](tenant-inventory-stock-balances.md)에 내부 예약·해제·확정과
이동 이력을 추가합니다. 호출자는 가맹점 권한을 확인하고 주문 라인 전체를 정규화해
전달합니다. [내부 라인 주문](tenant-order-line-snapshots.md)의 생성과 결제 전 취소는
각각 예약과 해제를 호출합니다. [라인 주문 결제 결과](tenant-line-order-payment-outcomes.md)는
검증된 승인과 확정 실패를 재고 확정·해제에 연결합니다. 미확정 결과는 예약을 유지합니다.

| 계약 | 잔량 및 재호출 |
|---|---|
| `reserve(merchantId, storeId, orderId, demands)` | 활성 가맹점·스토어에서 가용 수량이 충분한 각 SKU의 예약 수량만 증가합니다. 같은 범위·수량의 기존 활성 예약은 변경 없이 처리합니다. 부족 또는 미등록 잔량은 `INSUFFICIENT_STOCK`으로 트랜잭션을 되돌립니다. |
| `release(merchantId, orderId)` | 예약 수량만 감소시키고 상태를 `RELEASED`로 기록합니다. |
| `commit(merchantId, orderId)` | 실재고와 예약 수량을 함께 감소시키고 상태를 `COMMITTED`로 기록합니다. |

세 메서드 모두 쓰기 트랜잭션에 참여합니다. 주문·스토어·가맹점, SKU·예약 수량과
원본 라인은 복합 FK로 검증합니다. 동일 주문의 예약 생성은 고유 키로 경합을 조정하고,
완료 분기는 주문 예약 행을 잠급니다. 잔량 행은 모든 경로에서 SKU 순으로 갱신합니다.
여러 SKU 중 한 개라도 부족하거나 이동 기록에 실패하면 모든 변경이 롤백됩니다.

해제와 확정은 저장된 가맹점·스토어·수량을 사용하므로 가맹점이나 스토어 정지 이후의
기존 예약도 처리할 수 있습니다. 예약이 없거나 이미 같은 상태로 완료된 경우 두 메서드는
`false`를 반환합니다. 완료된 예약의 반대 전이 또는 다른 입력의 기존 예약 재사용은
`INVALID_STOCK_RESERVATION`으로 거부합니다. 미확정 결제의 자동 해제는 포함하지 않습니다.

이동 이력은 각 SKU 및 주문 예약의 전이를 한 번 기록합니다. 금액이나 주문 상태는 이동 이력으로
변경하지 않습니다. 초기 잔량을 포함한 기존 데이터는 V26에서 보정하거나 새 이력을 추정해 채우지
않습니다. 이력 행의 UPDATE·DELETE는 DB에서 차단합니다. 물리적으로 감소한 수량은
`COMMITTED` 수량으로, 예약 수량 변화는 `RESERVED`에 더하고 종료 전이에서 빼는 방식으로
해석합니다. 신규 입고·보정과 기존 잔량 기초 이력은 별도 계약입니다.

```bash
python3 scripts/test_ci_scope.py
./gradlew --no-daemon integrationTest --tests '*TenantStockReservationIntegrationTest'
```

통합 테스트는 다중 SKU 부족 롤백, 역순 경합, 멱등 처리, 타 가맹점·라인 수량 격리,
정지 후 완료 전이, 이력 불변 및 V25 업그레이드를 검증합니다.
