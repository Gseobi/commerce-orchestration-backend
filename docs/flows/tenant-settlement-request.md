# 가맹점 결제 승인에서 정산 요청까지

내부 결제 승인 서비스는 verifier가 가맹점·주문·결제 ID·금액·통화를 확인한 경우에만 주문을 `PAID`, 결제를 `APPROVED`로 전이합니다. 전이와 감사 기록, 정산 요청 outbox 저장은 같은 트랜잭션에서 처리합니다. 동일 승인 재호출은 기존 상태 검증에서 거부되며 outbox가 추가되지 않습니다.

`APP_TENANT_SETTLEMENT_ENABLED=true`를 설정하면 relay와 Kafka listener를 실행합니다. relay는 `commerce.tenant.settlement.requested`에 발행합니다. consumer는 가맹점과 주문이 일치하는 승인 outbox 및 `PAID` 주문을 조회하고 `REQUESTED` 정산 행을 생성합니다. outbox ID에 대한 DB 유니크 제약으로 같은 이벤트를 다시 처리해도 정산 행은 한 건입니다. 기존 정산 이력 행의 읽기 방식은 유지합니다.

Kafka 전송은 at-least-once를 전제로 합니다. 운영 배포에서는 브로커 ACL로 해당 토픽의 발행 권한을 relay에 제한해야 합니다. JSON 형식 오류는 재시도 대상에서 제외하고 DB 오류는 재시도합니다. 승인 verifier는 배포 환경에서 별도로 제공해야 합니다. 이 단계의 정산은 내부 요청 기록까지이며 지급과 대사는 후속 범위입니다.

## 가맹점 알림 intent

V13부터 새 `REQUESTED` 정산 행과 `READY` 알림 intent를 같은 트랜잭션에 저장합니다.
알림 저장 실패 시 정산 저장도 롤백됩니다. 중복 전달이나 기존 정산 행의 재전달은
새 알림을 만들지 않습니다. 전달 worker, 채널, 수신처는 후속 범위입니다.
[가맹점 알림 설계](../productization/tenant-notification-delivery-design.md)를 참고하세요.

## Relay 복구

Relay는 DB에서 이벤트를 선점하고 `PROCESSING` 상태 및 lease를 커밋한 뒤 Kafka를 호출합니다. lease에는 기존 outbox 버전을 사용합니다. DB 시각으로 lease가 만료되면 다른 worker가 새 버전으로 회수합니다. 이전 버전을 보유한 worker와 이미 만료된 worker의 완료 업데이트는 거부됩니다.

발행 실패 시 전역 backoff 및 시도 상한을 적용합니다. [주문에 고정된 정책](../productization/recovery-and-redispatch.md)이 있으면 그 재시도 한도도 적용합니다. 한도를 넘으면 `DEAD_LETTER`에 남습니다. 발행 성공 후 완료 기록 전 프로세스가 멈추면 Kafka에 재발행할 수 있고 consumer의 DB 제약으로 정산 행은 중복 생성되지 않습니다. 기본 lease는 90초이며 운영 설정은 Kafka producer의 최대 대기 시간을 고려해 결정합니다.

## 내부 dead-letter 조회

`TenantSettlementDeadLetterApplication.list`는 신뢰할 수 있는 actor ID의 활성
가맹점 membership과 `READ` 권한을 확인합니다. 해당 가맹점의 정산 요청
`DEAD_LETTER`만 반환하며 응답 필드는 outbox ID, 현재 버전, 실패 코드입니다.
첫 조회에는 cursor로 0을 전달하고, 다음 조회에는 직전 페이지의 마지막 outbox ID를
전달합니다. 조회 결과는 ID 오름차순으로 최대 100건입니다. 재등록 전 상태가 바뀌면
쓰기 경계의 버전 검사가 이전 조회 결과를 거부합니다.

## 내부 dead-letter 재등록

내부 호출자는 권한을 확인한 가맹점 ID, outbox ID, 조회한 이벤트 버전을
`TenantSettlementRecovery.requeue`에 전달합니다. 세 값이 일치하는 가맹점 정산
`DEAD_LETTER` 이벤트만 `READY`로 전환합니다. 같은 outbox ID를 유지하고 버전을
올리며 발행 재시도 예산을 초기화합니다. 동시 요청은 한 건만 성공하고, 다시
`DEAD_LETTER`에 도달해도 이전 버전으로 재등록할 수 없습니다.
재발행 후에도 정산 consumer는 같은 outbox ID로 정산 요청을 한 건만 유지합니다.

내부 운영자 진입점 `TenantSettlementRecoveryApplication.requeue`는 신뢰할 수 있는
인증 경계에서 받은 actor ID로 활성 가맹점 membership의 `WRITE`를 확인합니다.
재등록에 성공하면 `TENANT_SETTLEMENT_REQUEUED` 감사 기록을 같은 트랜잭션에서
저장합니다. 감사에는 가맹점·주문, Outbox ID, 재등록 전 버전, actor ID를 남깁니다.
감사가 실패하면 재등록도 롤백됩니다. 권한 거부나 버전 불일치로 상태가 바뀌지
않은 요청은 성공 감사로 기록하지 않습니다.

## 운영자 HTTP

OIDC 모드에서 검증된 access token의 issuer/subject로 호출자를 식별하고 매 요청 가맹점 membership을 확인합니다.

- `GET /api/merchants/{merchantId}/settlement-dead-letters?afterOutboxId=0`은 READ 권한으로 조회합니다. ID 오름차순 최대 100건의 outbox ID, 버전, 실패 코드를 반환합니다. 다음 페이지에는 마지막 ID를 전달합니다.
- `POST /api/merchants/{merchantId}/settlement-dead-letters/{outboxId}/requeue?expectedVersion=3`은 WRITE 권한으로 조회 결과의 버전을 전달합니다. 성공 시 이벤트 재등록과 감사 기록을 커밋하고 `204`를 반환합니다. 실제 재발행은 relay에서 처리합니다.
- 토큰이 없거나 유효하지 않으면 `401`, 권한이나 활성 membership이 없으면 `403`, 숫자 입력이 잘못되었거나 버전이 누락되면 `400`입니다.
- 현재 가맹점에서 재등록 조건에 맞는 행이 없으면 `409 TENANT_SETTLEMENT_REQUEUE_CONFLICT`를 반환합니다. 타 가맹점의 ID, 없는 ID, 이전 버전과 이미 재등록한 요청에도 같은 응답을 사용합니다. 상태 확인이 필요하면 목록을 다시 조회합니다.

## 격리 환경에서 재현

```bash
./scripts/demo-tenant-settlement.sh
```

이 스크립트는 Java 21, Docker, Python 3이 필요합니다. Testcontainers가 빈 PostgreSQL과 Kafka를 시작하며 Flyway V1~V13를 적용합니다. 기존 Compose DB를 대상으로 실행하지 않습니다.

| 시나리오 | 기대 결과 |
|---|---|
| fixture 승인 및 승인 재호출 | 주문 `PAID`, 결제 `APPROVED`, 정산 `REQUESTED`, 승인 감사 1건, outbox 1건 |
| 정산 요청 재전달 | 동일 outbox에 연결된 정산 행 1건 |
| outbox 쓰기 실패 | 주문 `PAYMENT_PENDING`, 결제 `READY`, 승인 감사·outbox 0건 |
| worker 중단과 lease 만료 | 새 worker가 같은 outbox를 회수, 이전 worker의 완료는 거부, 정산 행 1건 |
| Kafka 발행 실패 결과 | backoff 중 선점 불가, 한도 도달 시 `DEAD_LETTER` |
| dead-letter 재등록 | 가맹점·버전 불일치 차단, 동시 재등록 한 건, 중복 정산 요청 방지 |

정상 경로는 테스트 Kafka 브로커를 사용합니다. worker 중단은 lease 시간을 DB에서 만료시켜 재현하고, 발행 실패 테스트는 실패 결과를 주입합니다. 실제 운영 브로커 장애와 처리량 측정은 별도 검증입니다.
