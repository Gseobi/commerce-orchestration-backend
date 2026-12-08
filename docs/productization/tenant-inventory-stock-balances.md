# P1 가맹점 재고 잔량 기반

V25는 [P1 카탈로그·주문 라인·재고 설계](tenant-catalog-inventory-contract.md)의
스토어별 SKU 잔량만 추가합니다. 내부 `TenantStockBalances` 호출자는 먼저 가맹점
권한을 확인합니다. 등록과 조회는 동일한 가맹점 범위의 활성 가맹점·스토어 잠금을 재사용합니다.

| 계약 | 현재 동작 |
|---|---|
| `open(merchantId, storeId, skuId, initialOnHand)` | 가맹점에 속한 SKU의 잔량을 처음에 한 번 등록합니다. 초기 실재고는 0 이상이고 예약 수량은 0입니다. 기존 행 또는 다른 가맹점·없는 SKU에는 변경 없이 `false`를 반환합니다. |
| `find(merchantId, storeId, skuId)` | 지정 범위의 실재고·예약 수량과 계산된 가용 수량을 조회합니다. 잔량 행이 없는 SKU는 빈 결과이며 가용 수량을 0으로 처리할 수 있습니다. 조회로 잔량을 만들지 않습니다. |

스토어가 지정 가맹점에 속하지 않거나 가맹점·스토어가 비활성이면 기존 스토어
검증 오류를 반환합니다. 판매 중지된 SKU도 수량을 관리할 수 있으므로 판매 가능 여부는
잔량 등록의 전제 조건에 포함하지 않습니다. 등록은 활성 스토어를 확인한 다음
`catalog::api`에서 같은 가맹점의 SKU 존재를 확인하고 해당 SKU가 삭제되지 않도록 잠급니다.

복합 기본 키가 동시 등록에서 한 건만 허용합니다. 두 복합 FK는 가맹점·스토어 및
가맹점·SKU 조합을 강제하고, DB 제약은 `on_hand >= reserved >= 0`을 적용합니다.
기존 주문·SKU에서 값을 추정하거나 잔량을 소급 생성하지 않습니다.
예약·확정·해제와 이동 원장, 주문·결제 연결 및 HTTP 노출은 후속 단위입니다.

```bash
python3 scripts/test_ci_scope.py
./gradlew --no-daemon integrationTest --tests '*TenantStockBalanceIntegrationTest'
```

PostgreSQL 통합 테스트는 빈 잔량, 동일 SKU의 스토어별 분리, 타 가맹점 FK 거부,
활성 상태 및 수량 제약, 호출자 트랜잭션 롤백과 동시 등록을 확인합니다.
CI는 Flyway 변경을 전체 검증으로 분류합니다.
