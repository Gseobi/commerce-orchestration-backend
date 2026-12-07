# 가맹점 정산 알림 템플릿 렌더링

`TenantNotificationTemplateRenderer`는 정산 요청 알림 intent의 `tenant.settlement-requested.v1` 키를
영문 평문으로 렌더링한다. 예를 들어 주문 ID가 `42`이면 다음 문장을 반환한다.

> A settlement request has been recorded for order #42.

내용은 내부 정산 요청 기록을 안내한다. 정산 완료나 지급 결과는 포함하지 않는다.
렌더러는 양의 주문 ID와 버전이 포함된 키만 입력받으며 저장소를 조회하지 않는다.
향후 전달 어댑터는 이미 가맹점 범위가 검증된 `TenantNotificationTransport.Delivery`의
`templateKey`와 `orderId`만 전달한다. 알 수 없는 키는 빈 결과로 반환하며 다른 버전으로 대체하지 않는다.

렌더링 결과에는 수신처 주소나 참조, 자격 증명, 주문 원문, 요청 키를 포함하지 않는다.
발송 워커·스케줄러와의 연결, 실제 채널, 현지화 및 템플릿 운영 관리는 후속 범위다.
기존 알림 전달 흐름은 [가맹점 알림 쓰기·전달 설계](tenant-notification-delivery-design.md)를 참조한다.
