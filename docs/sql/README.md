# SQL Guide

이 문서는 DB schema source of truth와 운영 점검용 SQL의 역할을 구분하기 위한 문서입니다.

이 프로젝트에서 실제 스키마 변경은 Flyway migration으로 관리하고, 
`docs/sql`은 outbox retry/dead-letter, notification admin operation처럼 운영 확인과 수동 점검이 필요한 상황을 설명하는 참고 SQL로 유지합니다.

## 1. Source of Truth

실제 DB 스키마의 source of truth는 `src/main/resources/db/migration` 아래 Flyway migration입니다.

- `V1__init.sql`  
  현재 엔티티 기준 초기 스키마
- `V2__outbox_retry_dead_letter.sql`  
  outbox retry / backoff / dead-letter 컬럼 및 인덱스 추가
- `V3__notification_admin_policy.sql`  
  notification handling policy, retry metadata, admin 재처리 지원 컬럼
- `V4__payment_idempotency.sql`  
  payment idempotency / provider transaction id / optimistic locking 컬럼과 partial unique index
- `V5__notification_retry_claim.sql`  
  notification retry claim을 위한 version 컬럼
- `V6__outbox_processing_claim.sql`  
  outbox publish claim을 위한 version 컬럼
- `V7__merchant_foundation.sql`
  merchants/stores, merchant FK, merchant별 store code unique 및 optimistic version
- `V8__merchant_membership.sql`
  merchant_memberships, merchant FK, merchant/actor unique, VIEWER/OPERATOR role check
- `V9__commerce_ownership_boundary.sql`
- `V10__tenant_order_store_snapshot.sql`
  7개 거래 table의 LEGACY/TENANT mode, owner FK/CHECK, parent scope/owner FK, immutable owner trigger

V9의 scope/order FK는 NOT VALID이며 기존 orphan 보존을 위한 단계적 제약입니다. 신규 참조에는 적용됩니다.
V10은 신규 TENANT 주문에 owner/store FK와 스토어 설정 snapshot을 요구합니다.
기존 snapshot 없는 V9 행은 backfill하지 않으며 기존 LEGACY 주문은 그대로 유지합니다.
ORM은 LEGACY 전용이지만 raw SQL/RLS 격리는 아닙니다. 아래 예시와 참고 SQL은 운영 legacy 점검용으로,
직접 실행 시 `ownership_mode = 'LEGACY'` 조건을 추가하고 TENANT row를 전역 변경하지 않습니다.
공유/운영 DB의 migration 실행은 table lock/backup/rollout 확인 후 승인된 배포에서만 수행합니다.

V7/V8은 기존 주문·결제·알림·outbox에 tenant ownership을 추가하지 않습니다.
현재 운영 SQL은 legacy orchestration 점검용이며 multi-tenant 운영 도구가 아닙니다.
UPDATE 예시는 영향 row와 이전 상태·외부 처리 결과를 확인하고 승인된 복구 절차에서만 사용합니다.
직접 UPDATE는 application의 audit/order 완료 복구/version 갱신을 실행하지 않습니다.
특히 notification IGNORED 변경만으로 order가 COMPLETED가 되지 않으므로 admin API와 동등한 복구로 보지 않습니다.

## 2. docs/sql의 역할

`docs/sql`은 migration 대체 문서가 아니라, 운영 확인과 수동 점검을 돕기 위한 참고 SQL 모음입니다.

즉,
- 스키마 변경은 Flyway migration에서 관리하고
- 조회 / 점검 / 운영 대응 예시는 `docs/sql`에서 확인합니다

## 3. 현재 문서 구성

- [outbox-retry-dead-letter-ddl.sql](outbox-retry-dead-letter-ddl.sql)  
  outbox 변경분만 따로 확인하기 위한 참고용 DDL
- [outbox-operations.sql](outbox-operations.sql)  
  상태 확인, retry 대상 확인, dead-letter 확인, 수동 재처리 예시
- [notification-admin-operations.sql](notification-admin-operations.sql)  
  notification 재처리 후보, 자동 재시도 후보, admin 무시 처리 예시

## 4. 적용 방식

- 애플리케이션 기본 / 로컬 / 통합 테스트 프로필은 Flyway를 자동 실행합니다.
- 단위 테스트용 `test` 프로필은 H2 `create-drop`을 유지하고 Flyway를 비활성화합니다.

## 5. 운영 점검 SQL

### payment_request_id 중복 확인

partial unique index가 있으므로 정상 운영 DB에서는 중복 row가 없어야 합니다. migration 전 데이터 점검이나 장애 조사 시 사용합니다.

```sql
select payment_request_id, count(*) as duplicate_count
from payments
where payment_request_id is not null
group by payment_request_id
having count(*) > 1
order by duplicate_count desc, payment_request_id;
```

### 오래 머무는 PROCESSING notification event 조회

```sql
select id,
       order_id,
       status,
       retry_count,
       next_attempt_at,
       last_attempt_at,
       failure_code,
       failure_reason
from notification_events
where status = 'PROCESSING'
  and last_attempt_at < now() - interval '10 minutes'
order by last_attempt_at asc, id asc;
```

### 오래 머무는 PROCESSING outbox event 조회

```sql
select id,
       order_id,
       topic,
       event_type,
       status,
       retry_count,
       next_attempt_at,
       last_attempt_at,
       failure_code,
       failure_reason
from outbox_events
where status = 'PROCESSING'
  and last_attempt_at < now() - interval '10 minutes'
order by last_attempt_at asc, id asc;
```

### DEAD_LETTER outbox event 조회

```sql
select id,
       order_id,
       topic,
       event_type,
       retry_count,
       dead_lettered_at,
       failure_code,
       failure_reason
from outbox_events
where status = 'DEAD_LETTER'
order by dead_lettered_at desc nulls last, id desc;
```

### due RETRY_SCHEDULED notification event 조회

```sql
select id,
       order_id,
       retry_count,
       next_attempt_at,
       last_attempt_at,
       failure_code,
       failure_reason
from notification_events
where status = 'RETRY_SCHEDULED'
  and next_attempt_at is not null
  and next_attempt_at <= now()
  and retry_count < 3
order by next_attempt_at asc, id asc;
```

### publish 대상 outbox event 조회

```sql
select id,
       order_id,
       topic,
       event_type,
       status,
       retry_count,
       next_attempt_at,
       failure_code,
       failure_reason
from outbox_events
where status in ('READY', 'RETRY_WAIT')
  and next_attempt_at <= now()
order by next_attempt_at asc, id asc;
```

## Kafka 소비 실패 검토 (V39)

[미처리 목록](consumer-failures.sql)은 오래된 50건을 보여 준다. 토픽별 소비 그룹 하나를 전제한다.
가맹점 소유자를 원문 없이 확정할 수 없으므로 운영 DB 전용이며 가맹점 API에는 노출하지 않는다.
운영 전 조회 권한과 검토 INSERT 권한을 분리하고 개인별 DB 로그인으로 접속한다.
공유 계정으로는 실제 검토자를 구분할 수 없다. 마이그레이션은 운영 계정이나 권한을 생성하지 않는다.

1. 브로커 보존 기간 내에 원본 위치와 이벤트 식별자를 확인하고 대상 가맹점의 처리 원장과 대조한다.
2. 이미 반영된 경우 ALREADY_APPLIED, 별도 복구 후 결과까지 확인한 경우 RECOVERED를 선택한다.
   원문 만료 등으로 판단이 어려우면 미처리 상태로 두고 대사를 요청한다.
3. 근거 문서의 UUID를 준비하고 아래 바인딩 예시로 한 건만 기록한다.
   결과가 0행이면 다른 검토자의 기록을 먼저 확인한다. 이 작업은 재발행하거나 오프셋을 바꾸지 않는다.

```sql
insert into tenant_consumer_failure_reviews
    (topic, partition_id, record_offset, outcome, evidence_ref)
values ($1, $2, $3, $4, $5)
on conflict do nothing
returning reviewed_by, reviewed_at;
```

원본 실패 기록은 유지한다. 토픽 재생성 또는 소비 그룹 확장 전에는 기존 좌표의 재사용을 방지할 식별 체계가 필요하다.

## V41 기존 주문의 결제 대사

[후보 조회](legacy-payment-review.sql)는 운영자 전용 읽기 쿼리다. 애플리케이션이 기록한 주문 수정 시각과 같은 시간대의
기준 시각을 바인딩한다. 가장 오래된 50건을 보여 주며 결제 실패나 프로세스 종료를 확정하지 않는다.

| 분류 | 확인할 증거 |
|---|---|
| APPROVAL_IN_FLIGHT | 선점 후 호출 전 중단, 진행 중 호출, 응답 후 DB 반영 전 중단 모두 가능하다. 실행 작업자와 PG 원장을 함께 확인한다. |
| APPROVAL_UNKNOWN | 승인 결과 미확정 기록과 PG 승인 내역을 대조한다. |
| CANCELLATION_UNKNOWN | 취소 요청 또는 확인 필요 감사가 남은 승인 건이다. PG 취소 내역을 대조한다. |

내부 요청 키가 PG에 전달됐다고 가정하지 않는다. 주문 ID, 금액, 통화와 외부 거래 근거를 확인한다.
대사 근거가 없으면 상태를 바꾸거나 재승인·재취소하지 않는다. 이 뷰에는 상태 변경과 자동 복구 기능이 없다.
