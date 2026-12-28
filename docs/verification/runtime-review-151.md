# #151 운영 준비도 점검

2026-12-28 · [병합본 0844799](https://github.com/Gseobi/commerce-orchestration-backend/commit/08447992f120fcb3ab6058d0c821ed578a5af9db) · V46

**운영 용량과 장애 복구 목표는 미확정입니다.** [전체 CI](https://github.com/Gseobi/commerce-orchestration-backend/actions/runs/52224085357/job/161496552226)에서 기본 222건, 통합 255건, Python 17건이 통과했습니다. 아래 평가는 코드와 이 실행 기록에 근거합니다. 운영 트래픽과 실계약 공급자는 시험하지 않았습니다.

## 이전 점검 이후 바뀐 동작

[V36 점검](../operations/runtime-review-v36.md)의 세 지적은 다음과 같이 변경됐습니다.

- [웹훅 만료 처리](../../src/main/java/io/github/gseobi/commerce/orchestration/notification/service/StockWebhookStore.java)의 `expireClaims`는 가맹점 ID로 범위를 제한합니다.
- [기존 주문 Outbox](../../src/main/java/io/github/gseobi/commerce/orchestration/outbox/service/OutboxPublisherService.java)는 선점과 전송 결과 반영을 별도 트랜잭션에서 수행합니다. Kafka 응답 대기는 여전히 작업 스레드를 점유합니다.
- [스케줄러 설정](../../src/main/java/io/github/gseobi/commerce/orchestration/config/SchedulingConfig.java)은 기본 풀 외에 테넌트 정산·재고 부족·웹훅 전용 풀을 기능별로 활성화합니다. [각 풀](../../src/main/java/io/github/gseobi/commerce/orchestration/config/MeasuredScheduler.java)은 작업자 한 명이며 종료 대기는 10초입니다.

## 우선순위별 검증 계획

| 순서 | 확인한 코드와 잔여 위험 | 다음 실행과 판정 기준 |
|---|---|---|
| 1. 인증·개인정보 | [기본 설정](../../src/main/resources/application.yaml)은 disabled입니다. [SecurityConfig](../../src/main/java/io/github/gseobi/commerce/orchestration/security/SecurityConfig.java)는 이 모드에서 오류·상태 확인 외 요청을 거부합니다. OIDC는 허용한 경로와 메서드만 인증 후 통과시킵니다. | 배포 후보 환경의 OIDC 설정과 비밀 주입을 점검합니다. 합성 토큰으로 잘못된 발급자·대상, 권한 회수, 타 가맹점 접근을 거부하고 로그에 토큰·평문 주소가 남지 않는지 확인합니다. 운영 KMS의 키 폐기와 복원 이후 접근 거부는 별도 검증입니다. |
| 2. DB 전환·복원 | [V46](../../src/main/resources/db/migration/V46__tenant_redispatch_history.sql)은 출고 관련 세 테이블을 배타 잠금합니다. [재출고](../productization/recovery-and-redispatch.md)는 외부 조회 후 주문을 다시 잠그고 같은 키의 결과를 재확인합니다. | 합성 데이터로 쓰기 중단부터 V46 전환, 쓰기 재개까지 시간을 기록합니다. 불완전한 소포 이력은 마이그레이션이 거부해야 합니다. 복원 후 활성 출고·결제·정산 중복 0건을 확인합니다. |
| 3. Kafka 장애 격리 | [오류 처리기](../../src/main/java/io/github/gseobi/commerce/orchestration/infrastructure/kafka/TenantConsumerConfiguration.java)는 재시도 가능 오류에 1초 간격으로 두 번 재시도하고 JSON 처리 오류는 바로 격리합니다. 실패 기록에는 토픽·파티션·오프셋·오류 유형을 저장합니다. | 잘못된 메시지와 정상 메시지를 같은 파티션에 넣고 실패 기록 DB가 중단된 상황도 재현합니다. 복구 후 실패 기록의 누락·중복, 정상 메시지의 중복 처리, 소비 지연 해소 시간을 확인합니다. 소비자 그룹 추가 전에는 현재 토픽당 단일 그룹 전제를 재검토합니다. |
| 4. JVM·스레드·연결 풀 | [RuntimeBaseline](../../src/main/java/io/github/gseobi/commerce/orchestration/config/RuntimeBaseline.java)은 정식 Java 21.0.13.1 이상 21 계열을 요구합니다. [발행기](../../src/main/java/io/github/gseobi/commerce/orchestration/infrastructure/kafka/KafkaOutboxEventPublisher.java)는 send 이후 기본 3초까지 응답을 기다립니다. 이 시간은 배치 전체 제한이 아닙니다. | 동일 CPU·메모리 제한에서 정상·브로커 지연·복구 구간을 반복합니다. 풀별 점유율, DB 연결 대기, GC 중단, RSS, 주문 p95·p99와 미발행 건수를 함께 기록합니다. 지연 전후 다른 풀의 처리량과 종료 시 미완료 건 회수 여부를 비교한 뒤 풀 크기를 결정합니다. |

풀별 점유율은 동일 인스턴스에서 `commerce.scheduler.busy` 증가 초를 관측 구간 초로 나누어 계산합니다. 재시작 구간은 제외합니다. I/O 대기도 포함하므로 CPU 사용률이나 HTTP 요청 스레드 가용률로 해석할 수 없습니다.

## 복원 수치의 적용 범위

[복원 테스트](../../src/test/java/io/github/gseobi/commerce/orchestration/integration/StockRestoreIntegrationTest.java)는 V45에서 V46으로 전환한 뒤 30개 테이블을 대조합니다. 같은 CI에서 **V44** 대기 1건과 10,001건의 복원 시간은 각각 280ms와 309ms였습니다. 두 표본은 서로 다른 부하에서 한 번씩 측정했습니다. V46 복구 시간과 손실 허용 범위를 정하려면 장애 탐지부터 서비스 재개까지의 시간 및 마지막 정상 커밋과 복원 데이터의 차이를 별도로 측정해야 합니다.
