# 가맹점 주문 조회

API 조회 탭에서 매장 연결 후 가맹점 전체 주문의 최근 주문 조회를 선택합니다. 연결한 매장을 포함한 가맹점 전체 범위이며 READ 권한이 필요합니다. 데모 탭에서는 서버에 연결하지 않습니다.

- `GET /api/merchants/{merchantId}/orders?before=0`은 주문 번호 내림차순으로 최대 20건을 반환합니다. 이전 주문 조회는 응답의 next를 before에 전달합니다.
- 주문을 선택하면 `GET /api/merchants/{merchantId}/orders/{orderId}`로 현재 상태를 확인합니다. 가맹점과 주문 번호, 통화와 금액을 대조하고 목록의 원본 금액 문자열을 표시합니다. 상세 API의 숫자 ID가 JavaScript 안전 정수 범위를 넘으면 상세 표시를 중단합니다.
- 매장 변경이나 인증 실패 시 목록과 상세가 초기화됩니다. 실제 환불, 정산 실행, 상품명과 단가별 주문 품목 조회는 지원하지 않습니다.

frontend에서 npm test와 npm run build를 실행합니다. 브라우저에서는 최근 주문, 상세 열기와 닫기, 이전 주문, 빈 응답, 권한 만료 후 화면 초기화를 점검합니다.

## 취소와 예약 해제

CREATED 상태의 주문만 취소 버튼이 표시됩니다. 확인 후 WRITE 권한으로 POST /api/merchants/{merchantId}/orders/{orderId}/cancel 을 한 번 호출합니다. 서버에서 취소와 예약 해제를 한 트랜잭션에서 처리합니다. 보유 수량을 추가 입고하지 않습니다. 응답이 불명확하면 자동 재전송하지 않고 최근 주문과 재고를 다시 조회합니다.

READ 권한으로 GET /api/merchants/{merchantId}/orders/{orderId}/reservations 에서 매장과 SKU별 수량 및 RESERVED, RELEASED, COMMITTED 상태를 조회합니다. 예약 기록이 없는 주문은 해제 완료로 표시하지 않습니다. 취소 후 예약 조회만 실패하면 취소 상태와 예약 조회 결과를 따로 확인하세요.

## 내부 결제·정산

GET /api/merchants/{merchantId}/orders/{orderId}/financial-status 는 주문 상태와 가맹점별 가장 큰 ID의 결제 및 정산 상태를 한 DB 스냅샷으로 읽습니다. 기록이 없으면 기록 없음으로 표시합니다. PG 승인 확인이나 실입금 확인은 별도입니다. [대시보드 집계 설계](merchant-dashboard.md)를 참고합니다.
