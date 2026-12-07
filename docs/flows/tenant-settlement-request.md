# 가맹점 결제 승인에서 정산 요청까지

내부 결제 승인 서비스는 verifier가 가맹점·주문·결제 ID·금액·통화를 확인한 경우에만 주문을 `PAID`, 결제를 `APPROVED`로 전이합니다. 전이와 감사 기록, 정산 요청 outbox 저장은 같은 트랜잭션에서 처리합니다. 동일 승인 재호출은 기존 상태 검증에서 거부되며 outbox가 추가되지 않습니다.

`APP_TENANT_SETTLEMENT_ENABLED=true`를 설정하면 relay와 Kafka listener를 실행합니다. relay는 `commerce.tenant.settlement.requested`에 발행합니다. consumer는 가맹점과 주문이 일치하는 승인 outbox 및 `PAID` 주문을 조회하고 `REQUESTED` 정산 행을 생성합니다. outbox ID에 대한 DB 유니크 제약으로 같은 이벤트를 다시 처리해도 정산 행은 한 건입니다. 기존 정산 이력 행의 읽기 방식은 유지합니다.

Kafka 전송은 at-least-once를 전제로 합니다. 운영 배포에서는 브로커 ACL로 해당 토픽의 발행 권한을 relay에 제한해야 합니다. JSON 형식 오류는 재시도 대상에서 제외하고 DB 오류는 재시도합니다. 승인 verifier는 배포 환경에서 별도로 제공해야 합니다. 이 단계의 정산은 내부 요청 기록까지이며 지급과 대사는 후속 범위입니다.
