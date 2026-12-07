# 가맹점 알림 쓰기·전달 설계

[제품화 진행 현황](saas-progress.md)의 1B 산출물이다. V13은 알림 intent 쓰기 경계를 구현하고 V14는 tenant worker와 전달 포트를 연결한다. V15와 V17은 [수신처 참조와 전달 전 확인](tenant-notification-recipient-binding.md)을 연결한다. 실제 채널과 연락처 조회는 후속 범위다.

## 기존 경계

- `TenantNotificationStatusService`는 `notification_events`의 `TENANT` 행에서 가맹점·주문 범위의 최근 상태를 읽는다. 가맹점 정산 요청 생성 시 V13의 `READY` 알림 intent를 기록한다. V14의 전달 경계는 테스트용 어댑터로 검증한다.
- `NotificationApplication`과 `NotificationRetryProcessor`는 기존 LEGACY 흐름이다. 엔티티 조회는 `@SQLRestriction`으로 LEGACY 행을 제한하고, 재시도 선점 쿼리도 `ownership_mode = 'LEGACY'`를 명시한다. 기존 성공 경로는 주문 완료까지 호출한다.
- V9는 tenant 소유권과 동일 가맹점·주문의 FK를 제공한다. [가맹점 정산 처리](../flows/tenant-settlement-request.md)는 결제 승인 Outbox 이후 Kafka로 `REQUESTED` 정산 행을 멱등 생성한다. 이 상태가 의미하는 범위는 내부 정산 요청 등록까지다.

## 생성 시점과 멱등 키

첫 시나리오는 **가맹점 운영자에게 주문의 내부 정산 요청이 등록됐음을 알리는 것**이다. 정산 요청 서비스가 새 `REQUESTED` 행을 삽입한 경우, 저장된 정산 ID·주문 ID·가맹점 ID로 notification의 내부 tenant 쓰기 API에 알림 생성을 요청한다. settlement → `notification::api` 의존성을 명시하고, 외부 발송은 이 호출 경계 밖에 둔다.

정산 삽입과 알림 intent 적재는 같은 DB 트랜잭션에 참여한다. 적재 실패 시 둘 다 롤백되고 정산 이벤트를 다시 처리한다. 커밋 이후 Kafka 재전달은 기존 source Outbox 제약으로 같은 정산을 한 번만 생성한다. 최초 적용은 기능 도입 후 새로 삽입된 정산 행을 대상으로 하며, 이미 존재하는 정산을 재전달해도 소급 생성하지 않는다. 외부 발송 결과는 정산과 주문의 상태를 바꾸지 않는다.

| 계약 | 설계 |
|---|---|
| DB 멱등 키 | 최초 단일 채널·수신처 기준 `(merchant_id, source_settlement_id, event_type)`의 tenant 전용 유니크 제약과 원자적 insert-on-conflict. 동일 알림에 대한 재시도는 행 ID를 유지한다. |
| 소유권 | 작성 명령과 저장·claim·완료 조건에 `TENANT` 범위를 적용한다. 정산 원본은 `merchant_id`·`order_id`·정산 ID가 일치해야 한다. 기존 주문 FK에 더해 이 정산 참조 조건을 migration과 통합 테스트에서 보장한다. |
| 스키마 | 새 원본 정산 ID, 이벤트 유형, lease 등 tenant 전용 필드만 확장하고 기존 LEGACY 행은 backfill하지 않는다. tenant 조회는 기존 `TenantNotificationStatusQuery`를 유지한다. |
| 저장 데이터 | 가맹점·주문·정산 식별자, 버전이 있는 템플릿 키, 가맹점 범위 수신처 참조, 고정된 채널만 사용한다. 알림 본문·주문 설명·전화번호·이메일·인증값은 이벤트와 운영 로그에 기록하지 않는다. |
| 수신처 | 실제 전송 직전 활성 수신처를 가맹점과 참조 키로 조회한다. 설정이 없거나 참조가 폐기되면 발송을 멈추고 운영 확인 상태로 남긴다. 수신처 설정의 소유권·회수 계약은 구현 전에 확정한다. |

여러 채널이나 수신처에 fan-out할 때는 전송 대상 단위의 키를 별도로 정의한다. 초기 경로는 외부 계정을 연결하기 전에 fake delivery adapter로 검증한다.

## V13 구현 범위

새 정산 요청이 있어야 `SETTLEMENT_REQUESTED` intent를 한 건 추가한다. 기록에는 가맹점·주문·정산 ID와
`tenant.settlement-requested.v1` 템플릿 키를 남긴다. 복합 FK가 가맹점·주문·정산의 일치를 검증하고,
tenant 전용 유니크 인덱스가 논리 이벤트 중복을 차단한다. 기존 정산 행이나 LEGACY 알림을
backfill하지 않는다. 채널과 수신처는 후속 전달 단계에서 결정한다.

## V14 전달 워커

V14는 가맹점 정산 intent만 DB 시각으로 선점합니다. 행 잠금과 `SKIP LOCKED`로 병렬 선점을
조율하고, 커밋된 버전과 lease를 확인해 완료합니다. 어댑터 호출은 트랜잭션 밖에서 실행하고,
가맹점과 알림 ID에 기반한 같은 요청 키를 재시도에 전달합니다.

- 접수 확인은 `SENT`, 확정 미접수는 30초·60초 backoff 후 재시도입니다. 세 번째 확정 미접수는 운영 확인으로 전환합니다.
- 영구 거부, 결과 미확정, 예외, lease 만료는 `MANUAL_INTERVENTION_REQUIRED`로 전환합니다. 만료된 선점은 다시 발송하지 않고, 이전 worker의 완료도 거부합니다.
- scheduler는 기본 비활성입니다. `app.tenant-notification.enabled=true`에는 실제 `TenantNotificationTransport` bean이 필요합니다. 테스트용 어댑터는 테스트에서만 사용합니다.
- 기본 lease는 90초, scheduler 간격은 5초이며 한 주기당 만료 건과 처리 건은 각각 최대 20건입니다. 실제 provider와 연결할 때는 호출 timeout과 lease를 함께 검증해야 합니다.
- 저장하는 실패 정보는 고정 코드이며, 주문·정산 상태는 전달 결과의 영향을 받지 않습니다.

## 실제 전송과 재시도 계약

tenant worker의 저장소와 scheduler는 LEGACY processor에서 분리한다. 기존 구현의 조건부 선점, due time, backoff, retry 상한, 수동 확인 전환 패턴을 재사용한다. DB 시각을 기준으로 `READY` 또는 전송 시각이 지난 `RETRY_SCHEDULED` 행을 `PROCESSING`으로 선점하고 version·lease를 커밋한 뒤, 트랜잭션 밖에서 adapter를 호출한다. 완료 갱신은 가맹점, event ID, `PROCESSING` 상태, 선점 version, 유효한 lease를 함께 확인한다.

| 결과 | 상태 전이와 처리 |
|---|---|
| provider 접수 확인 | `PROCESSING → SENT`. 최초 단계의 `SENT`는 provider 접수 확인이며 실제 수신 확인은 별도 receipt 계약이다. |
| 전송 미접수가 확정된 일시 오류 | retry 예산 안에서 `RETRY_SCHEDULED`로 전환하고 backoff 적용. 예산이 소진되면 `MANUAL_INTERVENTION_REQUIRED`. |
| 영구 오류 또는 수신처 회수 | 고정 실패 코드와 함께 `MANUAL_INTERVENTION_REQUIRED`. 운영 절차에서 수신처와 전송 여부를 확인한다. |
| timeout 또는 worker lease 만료 | 결과가 불명확하면 운영 확인으로 보낸다. 동일 요청에 대한 provider 멱등 또는 결과 조회 계약이 검증된 adapter에서만, 계약의 유효 기간 안에 자동 재전송을 허용한다. |

재시도 가능한 adapter에는 같은 논리 알림에서 동일 provider 요청 키를 전달한다. 이 키는 외부 계정 범위에서 충돌하지 않아야 하며, retry count나 worker version을 포함하지 않는다. DB의 유니크 제약은 행 중복을 막고 완료 조건은 오래된 worker의 상태 덮어쓰기를 막는다. 실제 중복 발송 억제는 provider 계약과 요청 결과 확인에 의존한다. 메트릭은 결과·채널·정규화된 실패 분류만 태그로 사용한다.

## 후속 구현과 검증 기준

1. **쓰기 경계 구현 완료**. 정산 원본과 가맹점·주문 일치, 병렬 중복 이벤트 한 건, 알림 적재 실패 시 정산 트랜잭션 롤백, 기존 정산 재전달 시 소급 생성 없음, LEGACY 읽기·재시도 회귀, Modulith 경계를 검증한다.
2. **tenant worker와 fake adapter 구현 완료**. 경쟁 선점 한 건, lease 만료 후 stale 완료 거부, retry/backoff와 상한, 결과 불명확 시 무조건 재발송하지 않는 경로, 처리 후 주문·정산 상태 불변을 검증한다. 로그와 저장 데이터에서 수신처 원문과 provider 응답 본문이 배제되는지도 확인한다.
3. **수신처 참조와 실제 첫 채널**. 가맹점별 수신처 참조 저장·폐기와 전달 직전 확인을 구현했다. 실제 provider의 멱등·receipt·오류 계약 및 timeout을 검증한 뒤 별도 변경으로 진행한다. 운영자 재처리 HTTP와 다중 채널은 별도 후속 범위다.
