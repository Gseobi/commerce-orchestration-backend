# 가맹점 정산 알림 운영 확인 조회

내부 `TenantNotificationManualReviewApplication.list`는 호출 시점에 신뢰된 actor의 가맹점
`READ` 권한을 확인한다. 권한이 있는 가맹점의 `TENANT` 정산 요청 알림 중 현재
`MANUAL_INTERVENTION_REQUIRED` 상태인 항목만 반환한다. 조회는 기존 가맹점·ID 인덱스와
운영 상태 조건을 사용하며 스키마 변경은 없다.

| 필드 | 의미 |
|---|---|
| `notificationId`, `orderId` | 운영 대상 알림과 관련 주문 식별자 |
| `failureCode` | 현재 워커가 저장하는 운영 확인 코드를 허용 목록으로 노출. 누락 또는 분류 전 코드는 `DELIVERY_UNCLASSIFIED` |
| `createdAt`, `lastAttemptAt`, `updatedAt` | DB의 생성·마지막 선점·최근 상태 변경 시각. 마지막 선점이 없으면 `lastAttemptAt`은 null |
| `nextAfterNotificationId` | 다음 페이지가 확인되면 해당 페이지의 마지막 알림 ID. 추가 행이 없으면 null |

첫 페이지 커서는 `0`이다. 페이지는 ID 오름차순 최대 100건이며 다음 페이지는 전달받은
ID보다 큰 항목을 읽는다. 현재 상태를 조회하므로 이미 지나간 낮은 ID가 새로 운영 확인 상태가
된 경우에는 커서 `0`부터 다시 조회해야 한다. ID 순서는 상태 변경 시각 순서를 의미하지 않는다.

`DELIVERY_OUTCOME_UNKNOWN`과 `DELIVERY_LEASE_EXPIRED`만으로 외부에서 수신하지 않았다고
판정할 수 없다. 운영자는 수신처 설정 상태나 제공자 전송 이력 등 별도 근거를 확인한다.
조회는 발송·재시도·재등록을 실행하지 않으며 수신처 참조·주소, 본문, 원본 provider 오류를
반환하지 않는다. 운영자 조치 명령은 후속 범위다.


## OIDC HTTP 조회

`GET /api/merchants/{merchantId}/settlement-notifications/manual-review?afterNotificationId=0`은
OIDC에서 검증된 actor로 위 내부 서비스를 호출한다. 가맹점의 READ 권한은 내부 서비스가
요청마다 확인한다. `ApiResponse`의 `data`에는 `entries`와 `nextAfterNotificationId`가 담긴다.
커서를 생략하면 0을 사용한다. 응답의 시각 필드는 DB에 저장된 offset 없는 시각을 반환한다.

| 조건 | 응답 |
|---|---|
| 유효한 READ 권한 | 200, 가맹점 범위의 운영 확인 페이지 |
| 변환할 수 없거나 범위를 넘는 ID·커서, 음수 커서 | 400 BAD_REQUEST |
| 토큰 누락·오류 | 401 UNAUTHORIZED |
| 가맹점 권한 부족·회수 | 403 FORBIDDEN |

demo/disabled 모드에서는 경로가 차단된다. 이 경로는 GET만 허용한다.
[OpenAPI](../openapi/openapi.yaml)에서 요청·응답 명세를 확인할 수 있다.
