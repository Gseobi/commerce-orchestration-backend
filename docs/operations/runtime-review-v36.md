# V36 설계 및 자원 사용 점검

2026-12-18 · [#95 병합본 ac5bf4f](https://github.com/Gseobi/commerce-orchestration-backend/commit/ac5bf4fad45b9949151c6ac839a960629faf83ff)

## 판정

테넌트 정산의 짧은 선점·완료 트랜잭션, 중복 억제, 주문별 정책 버전 고정은 유지한다.
부하를 늘리기 전에 웹훅 만료 처리 범위, 외부 I/O 대기와 트랜잭션 경계, Kafka 장애 격리를 검증한다.
아래 우선순위는 코드에서 확인한 실패 경로를 기준으로 한다. 실제 장애 빈도나 처리량은 미측정이다.

## 구현과 설계 대조

| 영역 | 확인한 구현 | 남은 차이 |
|---|---|---|
| 주문·재고 | TenantOrderCommandService에서 중복 SKU 합산, 정렬 후 잠금, 가격 스냅샷 및 재고 예약. 입력 최대 100행 | SKU별 잠금과 개별 INSERT의 왕복 비용을 1·10·100개 SKU로 비교해야 한다. 일괄화해도 잠금 순서는 유지한다. |
| 복구 정책 | #90 정산 발행기 연계, #92 감사 실패 롤백, #93 관리 API, #94 발행 경쟁, #95 주문별 이력 조회 | #88 진척표의 발행기 연계는 이미 구현됐다. 수동 판단에서 정책 누락은 수동 검토이고, 자동 발행은 미지정 주문에 전역 규칙을 적용한다. |
| 재시도 | 전역 한도 3은 최초 실패를 포함한 시도 수다. 주문 정책 한도는 최초 발행 이후 재시도 수다. | 정상적으로 실패가 기록되는 구간에서 자동 재시도는 최대 min(2, 주문 한도)회다. 수동 재등록은 횟수를 초기화한다. 작업자 장애와 임대 회수에 따른 중복 전송은 이 산식 밖이다. |
| 정산·배송 | 정산 요청은 내부 REQUESTED 기록까지다. 재출고 사전 검사에서 주문과 확정 수량을 대조한다. | 실제 지급·환불 및 택배사 접수 확인은 미구현이다. 사전 검사 결과로 새 출고를 승인하지 않는다. |

## 우선순위와 재현 조건

### 1. 웹훅 만료 처리의 가맹점 경계

[StockWebhookStore.claim](../../src/main/java/io/github/gseobi/commerce/orchestration/notification/service/StockWebhookStore.java)은
선점 전에 만료된 PROCESSING 전체를 REVIEW로 바꾼다. 후속 선점 쿼리만 가맹점과 목적지를 제한한다.
따라서 A용 작업자가 B의 만료 상태까지 바꿀 수 있다. 타 가맹점으로 메시지가 전송됐다는 증거는 없다.
배치가 차면 같은 갱신문을 한 주기에 최대 20회 실행한다. V29의 due 인덱스는 READY와 RETRY만 대상으로 한다.

- 가맹점별 회수라면 이벤트 소유권으로 범위를 제한한다. 전역 회수가 의도라면 별도 역할과 실행 주기로 분리한다.
- A·B 만료 행과 정상 처리 중인 행을 섞어 검사한다. A 전용 실행에서 B 상태 불변, 불확실한 결과의 자동 재발송 0건을 확인한다.
- 격리 DB에서 갱신 대상 SELECT의 실행 계획과 버퍼 읽기를 비교한 뒤 제한 배치와 만료 인덱스를 결정한다.

### 2. 공유 스케줄러와 장기 트랜잭션

[설정](../../src/main/resources/application.yaml)과 SchedulingConfig에서 전용 스케줄러나 풀 크기 지정이 없다.
[Spring Boot 4.0 문서](https://docs.spring.io/spring-boot/4.0/reference/features/task-execution-and-scheduling.html)에 따르면
가상 스레드를 켜지 않은 기본 ThreadPoolTaskScheduler는 한 스레드로 시작한다.
소스에 스케줄 작업은 6개다. 기본 설정은 LEGACY Outbox만 켜며 나머지는 기능 플래그에 의존한다.
해당 한 스레드는 HTTP 요청 처리나 Kafka 리스너의 전체 스레드 수와 별개다.

- LEGACY OutboxPublisherService.publishReadyEvents는 한 트랜잭션에서 후보 최대 100건을 순차 처리하고 Kafka 결과를 기다린다.
  후반부 롤백 시 이미 발행된 메시지와 DB가 어긋날 수 있다. 첫 성공 후 후속 DB 쓰기 실패를 주입하고 재발행 중복을 검증한다.
- TENANT는 TenantDeliveryStore의 선점과 완료를 독립 트랜잭션으로 분리한다. 네트워크 대기는 스케줄러에 남는다.
  LEGACY도 선점 커밋, 외부 전송, 버전 조건부 완료로 분리하되 강제 중단 복구를 함께 구현한다.
- Kafka 응답을 매번 3초 기다리면 한 배치의 응답 대기 합은 100 × 3초 = 300초다.
  웹훅은 20 × 5초 = 100초다. 두 값 모두 가정에 따른 예시이며 관측값이나 상한이 아니다.
  fixedDelay 5초는 작업 종료 후 대기 시간이다. 배치 시간과 개별 이벤트의 90초 임대 시간은 구분한다.
- PaymentService의 외부 승인·취소는 트랜잭션 안에서 ExternalPaymentProviderClient.block을 사용한다.
  기본 mock과 구분해 외부 모드에서 지연을 주입한다. 호출을 분리할 때 중간 상태·멱등 키·결과 확인 절차를 먼저 정의한다.
- 작업별 지연과 DB 대기 시간을 수집한 뒤 정산, 웹훅, 일반 유지 작업의 실행 자원을 분리한다. 무제한 병렬화는 보류한다.

### 3. Kafka 전송과 소비의 장애 경계

정산·재고 이벤트는 주문 ID 키와 별도 토픽·그룹을 사용한다. DB 상태를 먼저 확정하고 재전달을 허용한다.
정산은 원본 Outbox ID 유일성, 재고 알림은 이동 ID 기반 중복 방지를 유지한다.
서로 다른 토픽 간 도착 순서에 의존하지 않는다. 발행 성공은 소비·외부 수신 완료와 구분한다.

- KafkaOutboxEventPublisher는 send 후 Future.get으로 기다린다. [Kafka producer 설정](https://kafka.apache.org/41/configuration/producer-configs/)의
  max.block.ms가 관여하는 메타데이터·버퍼 대기는 get 시간과 별개다. 타임아웃 이후 늦은 성공도 가능하다.
  실제 클라이언트 설정에서 max.block.ms, delivery.timeout.ms, 요청 시간, 임대 회수 시점을 함께 확인한다.
- publishTimeout.toSeconds()는 500ms를 0초로 만든다. InterruptedException도 일반 예외로 처리한다.
  밀리초 단위와 양수 검증, 인터럽트 복원 및 배치 중단을 함께 테스트한다.
- TenantConsumerConfiguration은 JSON 처리 예외를 재시도에서 제외하고 재시도 가능한 예외에 1초 고정 무제한 재시도를 설정한다.
  지속 장애가 후속 처리와 lag에 미치는 영향을 확인한다. 소비 실패 전용 격리 저장 경로는 확인되지 않았다.
  DB 발행 DEAD_LETTER는 소비자 오류를 담지 않는다. 잘못된 JSON, JSON null, 영구 제약 위반, DB 일시 중단을 구분해
  유실 없이 격리·재처리하고 정상 후속 레코드가 진행되는지 검사한다. 원문과 개인정보를 로그로 남기지 않는다.
- Compose는 로컬 단일 브로커와 토픽 자동 생성 구성이다. 내부 Kafka UI는 kafka:9092로 접속하지만
  브로커가 localhost를 광고한다. 포트 변경 시 컨테이너와 호스트 양쪽에서 메타데이터 조회와 실제 발행·소비를 검증한다.
  운영 파티션·복제·보존 정책은 로컬 구성으로 판정할 수 없다.

### 4. 코드 품질과 모듈 경계

- Java 운영 소스 284개, 10,505행. Java·SQL·YAML·Gradle·Markdown 494개에서 CR 및 최종 LF 누락 0건,
  Java 탭 0건이다. 운영 Java 140자 초과 13행은 검토 후보이며 저장소 위반 판정 기준은 아니다.
- MerchantOfferController, MerchantRecoveryPolicyController, MerchantStockThresholdController 등에서
  본문 크기 제한·JSON 파싱 검사가 반복된다. 공통 파서에 크기와 형식 검증만 모으고 도메인별 값 검증은 분리한다.
  중복 키·후행 JSON·권한 검사 순서에 대한 기존 테스트를 유지한다.
- TenantSettlementDeliveryStore가 주문 정책 테이블을 읽고 OrderRecoveryService와 동일한 감사 테이블에 직접 쓴다.
  Java 모듈 경계 테스트는 SQL의 테이블 소유권까지 검사하지 않는다. 순환 의존 없는 공통 포트로 판단 기록을 모으고
  #92의 상태 변경·감사 원자성 테스트를 유지한다. GLOBAL_LIMIT_REACHED 코드도 공통 정의로 관리한다.

## 실측 절차

현재 검토 환경에는 Docker CLI·소켓이 없고 Gradle 9.4.1 다운로드가 차단됐다.
#94와 #95의 CI는 브랜치별 기능 회귀 근거이며 병합본의 성능 자료가 아니다.
빌드 도구의 힙 옵션은 서비스 JVM 설정이 아니다. JDK 21 프로세스의 실제 자원 한도와 GC 설정을 먼저 기록한다.

1. 격리된 PC에서 합성 데이터와 테스트 수신처만 사용한다. 커밋·기능 플래그·CPU 한도·RAM·DB 풀·파티션 수를 기록한다.
   기본 모드, 정산만 활성화, 정산·재고·웹훅 동시 활성화를 같은 데이터로 비교한다.
2. 예시로 2분 예열, 5분 정상, 1분 브로커 지연, 5분 회복을 3회 반복한다. 매번 처리량과 요청 p95/p99,
   마지막 성공 시각, 가장 오래된 미처리 이벤트 나이, DB 연결 대기 및 중복 행 수를 기록한다.
3. 스케줄러 여유율은 동일 관측 구간에서 100 × (1 − 전체 실행 점유 시간 합 / (고정 스레드 수 × 관측 시간))으로 계산한다.
   구간 밖 시간은 제외한다. 외부 대기도 점유 시간이다. 작업별 시작 지연은 실제 시작 − 직전 종료 − fixedDelay로 측정한다.
   HTTP 활성 스레드와 최대치, DB active·pending·획득 지연, Kafka 파티션별 lag는 각각 따로 기록한다.
4. 운영 환경에 관리 엔드포인트를 추가 공개하지 않는다. 로컬 JDK 도구로 대상 프로세스를 확인하고 같은 구간을 기록한다.

```sh
jcmd -l
jcmd "$PID" VM.flags
jcmd "$PID" GC.heap_info
jcmd "$PID" Thread.print -l
jcmd "$PID" JFR.start name=commerce settings=profile duration=120s filename=commerce.jfr
docker stats --no-stream
```

5. JFR로 할당률, GC 정지, 소켓·잠금 대기와 CPU 샘플을 구분한다. 호스트 RSS, CPU 제한, 디스크 지연·WAL 증가,
   브로커 저장량 및 네트워크 처리량과 대조한다. 덤프와 녹화 파일은 민감 정보 검토 전 외부 공유하지 않는다.
6. 동일 주문의 정산 중복, 가맹점 간 의도하지 않은 상태 변경, 감사 누락이 모두 0건인지 확인한다.
   부하 종료 후 backlog와 lag가 감소하고 DB 대기가 정상 구간으로 회복되는지 확인한다.
   처리량·지연 합격선은 목표 부하와 서비스 수준이 정해진 뒤 확정한다.

[기존 관측 지표와 경보 후보](observability-alert-candidates.md) · [복원 절차](local-readiness-and-restore.md)
