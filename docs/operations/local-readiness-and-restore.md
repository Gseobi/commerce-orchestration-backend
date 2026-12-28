# 로컬 준비 상태와 복원 점검

이 문서는 프로젝트의 Docker Compose와 로컬 앱을 점검합니다. Java 21, Docker Compose,
curl, Python 3을 사용합니다. 테스트 결과를 기록할 때는 `git rev-parse HEAD`로
실행한 커밋을 함께 남깁니다.

## 준비 상태

한 터미널에서 Compose를 시작하고 앱을 실행합니다.

```bash
docker compose up -d postgres kafka
SPRING_PROFILES_ACTIVE=local APP_SECURITY_MODE=disabled ./gradlew bootRun
```

다른 터미널에서 다음을 실행합니다. 앱을 8080 이외의 포트로 실행했다면
`LOCAL_HTTP_PORT`로 해당 포트를 지정합니다.

```bash
./scripts/check-local-readiness.sh
```

| 검사 | 통과 조건 |
|---|---|
| PostgreSQL | Compose의 postgres 컨테이너에서 애플리케이션 DB로 연결 |
| Flyway | 기본 schema의 성공 이력 중 마지막 버전이 현재 checkout의 최신 SQL migration과 일치하고 실패 이력이 없음 |
| Kafka | Compose의 kafka 컨테이너에서 broker에 접속해 topic 목록을 요청할 수 있음 |
| 애플리케이션 | loopback의 Actuator health가 HTTP 성공 및 JSON `UP` 반환 |

스크립트는 DB·메시지 상태를 바꾸거나 컨테이너를 시작·정리하지 않습니다. DB 비밀번호,
데이터 행 및 Kafka topic 목록은 결과에 출력하지 않습니다. 새 DB는 앱 기동과 migration이
끝난 뒤 검사합니다. Compose 기본 DB·Flyway history를 사용하며 운영 환경에는 별도
readiness·권한 검증을 적용합니다.

## 복원 리허설

1. 폐기 가능한 별도 DB에 현재 `main`의 Flyway를 적용합니다. 합성 merchant, 주문, 정산,
   Outbox fixture만 준비하고 원본 DB 이름과 migration 버전, 표별 행 수를 기록합니다.
2. 합성 데이터 DB에서 custom-format `pg_dump`를 생성합니다. 접속 문자열·비밀번호는 출력이나
   테스트 결과에 남기지 않습니다. 빈 별도 DB에 `pg_restore --exit-on-error --no-owner`로 복원합니다.
3. 원본과 복원 DB에서 가맹점·주문·정산·Outbox의 행 수와 외래 키가 가리키는 가맹점/주문을
   비교합니다. Flyway history와 대표 주문·Outbox 상태도 대조합니다.
4. 복원 DB를 대상으로 앱을 별도 포트에서 부팅합니다. 작업 스케줄러와 외부 전송 경로를
   비활성화하고, 앱 health와 대표 읽기 경로를 확인합니다. 사용한 DB와 커밋, 실제 복원 시간,
   발견된 차이를 기록합니다.
5. 지원하는 이전 스키마를 새 버전으로 올릴 때는 별도 복원본에서 순서대로 Flyway를 실행하고,
   기존 행 보존과 새 제약을 함께 확인합니다. 실패하면 migration과 잠금 원인을 기록하고
   새 복원본으로 재현합니다.

이 리허설과 CI 결과는 별도 기록입니다. 현재 코드의 PostgreSQL/Kafka 통합 검증은
[Verification Matrix](../verification-matrix.md)를 참고합니다. 운영용 RPO/RTO, 실제 백업
저장소 정책, 경보와 용량 기준은 운영 환경과 책임 범위를 정한 뒤 검증합니다.

## V29·V30·V32·V33·V34·V35·V36 재고 및 출고 복원 리허설

Docker와 Java 21 환경에서 `./gradlew integrationTest --tests '*StockRestoreIntegrationTest' --rerun-tasks`를 실행합니다.
결과 XML에서 실행 3건, 실패·오류·건너뜀 0건을 확인합니다. Docker가 없어서 건너뛴 결과는 성공으로 집계하지 않습니다.

테스트는 별도의 PostgreSQL 16 임시 컨테이너에서 V29, V29에서 V30·V32·V33·V34·V35·V36으로 올린 일곱 원본 DB의 합성 데이터를
pg_dump로 백업하고 각각 별도의 빈 DB에 pg_restore로 복원합니다.
각 원본과 복원본의 공통 14개 업무 테이블을 행 단위로 비교하고 REVIEW 상태, 외래 키와 감지 이력 변경 방지를 검사합니다.
애플리케이션·Kafka·웹훅은 기동하지 않습니다. 덤프는 컨테이너와 함께 삭제됩니다.
기존 로컬 DB와 Compose 리소스는 사용하지 않습니다. 실제 운영 데이터 규모, 장애 시 복구 시간,
별도 호스트 복원이나 V33 이후 업그레이드는 이 테스트에서 확인하지 않습니다.
V30에서는 기존 SKU의 빈 옵션 유지, 신규 옵션 조합의 복원, 중복 등록과 변경 거부도 검증합니다.
V32 이상에서는 웹훅 확인 기록과 출고·소포·소포 라인까지 총 18개 테이블을 비교하고 감사 기록 삭제와 출고 수량 불일치가 거부되는지 검사합니다.

V33·V34에서는 취소자·취소 키·처리 시각을 포함한 행을 대조하고 복원 후 취소자 변경을 거부합니다.
V34 이상은 취소 전 준비 정보 변경과 복원 후 소포 수정·라인 삭제도 거부해야 합니다.

V35 이상에서는 기존 SKU를 버전 0에서 1로 변경한 뒤 복원합니다. 이전 버전 조건으로 수정한 건수가 0이고 음수 버전이 거부되는지 확인합니다.
TenantCatalogSkuIntegrationTest는 두 편집자가 같은 버전을 읽고 동시에 변경할 때 한 건만 반영되며 최종 가격이 성공한 요청과 일치하는지 검증합니다.

V36에서는 20개 테이블을 대조합니다. 기존 주문은 정책 미지정, 새 주문은 버전 1로 유지되며
버전 2가 존재해도 복원 직후 정책 교체, 재시도 한도 변경, 판단 감사 삭제가 거부되어야 합니다.

## V40 격리 복원 검증

Docker 사용 환경에서 다음 명령을 실행한다.

```sh
./gradlew integrationTest --tests '*StockRestoreIntegrationTest' --rerun-tasks
```

테스트 전용 PostgreSQL 내부에서 원본과 복원 대상 DB를 분리한다. V40은 기존 V36의 20개 테이블과
소비 실패·검토, 배송지 암호문·열람 요청 감사 4개 테이블을 행 단위로 비교한다.
복원 후 미처리 오프셋만 남는지, 감사 삭제와 취소된 출고의 주소 추가가 거부되는지 검사한다.
주소는 합성 바이트이며 실주소와 KMS를 사용하지 않는다. 앱과 발송 워커를 기동하지 않는 DB 검증이다.
운영 백업 복호화, 만료 키의 파기 유지, 장애 복구 시간과 실제 네트워크 송신량은 별도로 측정해야 한다.

## V44 복원 부하 비교

Docker와 JDK가 준비된 저장소 루트에서 전체 검증을 실행합니다.

```bash
python3 scripts/ci_scope.py plan --full
python3 scripts/ci_scope.py integrationTest
```

StockRestoreIntegrationTest가 포함된 실행에서는 성공한 Gradle XML에서 RESTORE_V44 표본 두 건만 읽어 콘솔과 GitHub Actions 단계 요약에 표시합니다. 해당 테스트가 제외된 모듈 실행에서는 표를 생성하지 않습니다. 직접 Gradle을 실행한 경우 build/test-results/integrationTest 아래 해당 테스트 XML의 system-out을 확인합니다.

실패 대기 1건과 10,001건에 대해 아카이브 크기와 덤프·복원 시간, 복원 중 PostgreSQL 컨테이너의 루프백 제외 송신량을 비교합니다. 실행 명령 처리 시간과 배경 트래픽이 포함됩니다. 각 부하에서 한 번 측정하므로 운영 RTO나 RPO를 판정할 수 없으며 외부 서비스 호출 여부도 별도로 확인해야 합니다.

## V46 전환과 복원 후 쓰기 확인

위 전체 검증 명령을 사용합니다. StockRestoreIntegrationTest는 독립된 PostgreSQL 원본과 복원본을 매회 새로 만들어 세 번 실행합니다.

1. V45에서 소포 라인이 누락된 상태로 V46 전환을 시도합니다. 전환이 거부되고 스키마 이력과 출고 컬럼이 V45 상태여야 합니다.
2. 누락된 합성 라인을 채우고 취소된 원출고와 결제 검토 이력을 준비합니다. V46 전환 시작부터 후속 출고와 소포 라인 저장까지를 Upgrade to write로 측정합니다.
3. 원본 쓰기를 멈춘 상태에서 덤프를 시작합니다. 새 DB를 생성하고 복원한 후 30개 테이블의 행과 이력 보호를 검증합니다. 복원본에서 후속 출고 한 건을 취소하는 쓰기가 성공할 때까지를 Dump through verified write로 기록합니다.

두 측정 구간은 겹치지 않습니다. 수치는 CI 실행 환경의 단일 작성자 실험이며 별도 트래픽 차단, 운영 부하와 잠금 경합, 애플리케이션 재기동 또는 실제 사용자 재접속은 포함하지 않습니다. 백업 이후 쓰기 유실량과 운영 RPO·RTO는 이 결과로 추정하지 않습니다.
