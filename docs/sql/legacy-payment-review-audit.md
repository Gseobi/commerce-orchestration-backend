# 기존 결제 수동 검토 이력 (V45)

1. [대사 후보 조회](README.md#v41-기존-주문의-결제-대사)에서 주문 ID, 상태 시각, 분류, 금액과 통화를 함께 보관한다. 주문 시각과 같은 애플리케이션 시간대에서 조회 기준을 정한다.
2. 승인·취소 내역과 작업자 상태를 확인한다. 근거는 접근을 통제하는 별도 보관소에 남기고 내부 UUID만 전달한다. 확인에 실패한 경우에도 조사 기록 UUID를 생성한다.
3. 권한이 확인된 내부 호출자가 운영자 UUID를 인증 정보에서 얻어 `LegacyPaymentReviews.recordReview`에 전달한다. 이 서비스는 운영자 인증과 근거 검증을 위임하므로 일반 요청에 노출하지 않는다. HTTP 엔드포인트와 운영 화면은 제공하지 않는다.
4. `MATCH`는 대조 일치, `MISMATCH`는 불일치, `INCONCLUSIVE`는 근거 부족을 나타낸다. 어느 경우에도 검토 후보는 유지되며 재승인·취소·주문 확정·정산·이벤트 발행을 하지 않는다.

## 입력과 재시도

`app.payment.legacy-review.minimum-age`는 양수여야 한다. 기본값은 PT30M이며 운영 전 요청 처리 및 종료 대기 시간을 고려해 조정한다. 상태 시각이 기준 시각보다 오래된 기존 주문만 기록한다.
주문 잠금 후 후보 정보가 달라졌거나 조회 대상에서 빠졌다면 `NOT_ELIGIBLE`을 반환한다. 목록을 다시 확인한다.

최초 저장 결과는 `RECORDED`다. 응답 유실 시 동일 요청 UUID와 동일한 전체 입력을 재전송하면 `REPLAYED`가 반환된다. 같은 요청 UUID의 운영자 또는 입력을 바꾸면 거부한다.
추가 조사와 정정은 새 요청 UUID로 기록한다. 저장한 이력은 행 수정과 삭제를 차단하며 아래 조회로 확인한다.

```sql
select reviewed_at, request_id, operator_id, evidence_id, finding, review_reason,
       state_since, total_amount, currency
from legacy_payment_reviews
where order_id = $1
order by reviewed_at, request_id;
```

## 검증

`OrderOutboxHappyPathIntegrationTest`에서 중복 요청 경합, 운영자 불일치, 변경·신규 후보 차단, 삭제 거부, 재호출 및 이벤트 미발행을 확인한다.
V44 복원 테스트는 V45 이력 테이블을 다루지 않는다. 실제 외부 대사와 복원 후 이력 검증은 별도 작업으로 남긴다.
