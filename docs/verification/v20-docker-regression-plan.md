# V20 로컬 Docker 회귀 검증

> 이 계획의 전체 회귀·V19→V20·백업 복원은 [V26 PC 실행 결과](v26-regression-test-report.md)에서 완료했습니다.
> 더 오래된 V14 업그레이드 계획과 최신 main 후속 실행은 [Docker 후속 검증](docker-backlog-test-report.md)에서 확인합니다.

PR #43이 병합된 `main`의 `b0d7f53` 이후를 대상으로 합니다. 아래 절차는 실행 계획입니다.
실제 결과에는 테스트 대상 커밋과 통과·실패·건너뜀을 기록합니다.

## 1. 최신 main 전체 테스트

기존 변경이 있는 작업 트리를 유지하려면 별도 worktree에서 실행합니다.
Java 21, Docker daemon, Docker Compose, Python 3이 필요합니다.

```bash
git fetch origin
git worktree add --detach ../commerce-v20-local-check origin/main
cd ../commerce-v20-local-check
git rev-parse HEAD
java -version
docker info >/dev/null
./gradlew --no-daemon --no-parallel clean test integrationTest --rerun-tasks --stacktrace
python3 scripts/test_report.py
```

`integrationTest`는 Testcontainers의 격리된 PostgreSQL·Kafka를 사용합니다.
전체 회귀 결과는 `build/reports/tests/`에서 확인합니다. XML 집계는 두 suite 모두
실제 실행 건수가 있고 실패·오류·skip이 0이어야 통과합니다.

| 주요 범위 | 확인할 결과 |
|---|---|
| 주문 생성·취소 | 생성 요청 키의 재호출과 입력 충돌, 결제 진행 시 취소 거부, LEGACY 및 타 가맹점 격리 |
| 회원 초대·운영자 관리 | actor·가맹점·만료·권한 회수, 동시 소비 한 건, 감사 실패 시 변경 롤백 |
| 정산·알림 | 승인 재전달에도 정산·알림 한 건, 수신처 고정과 폐기, 불확실한 발송의 자동 재시도 차단, 운영 확인 조회 격리 |
| 자격 증명·모듈 경계 | 가맹점·제공자·환경별 참조 격리, 비활성 연결 및 Modulith 경계 검증 |

추가 작업 브랜치가 아직 열려 있다면 `main`의 결과와 섞지 않고, 각 PR의 대상 커밋을
고정한 별도 worktree에서 같은 명령을 실행합니다. 결합 회귀가 필요하면 분리된 worktree에
원격 브랜치를 임시 병합하고 새 SHA로 결과를 따로 기록합니다.

## 2. Compose와 V20 업그레이드 확인

기존 Compose 인스턴스가 사용 중이면 먼저 컨테이너 이름과 포트를 확인합니다.
이 저장소의 Compose는 고정 컨테이너 이름을 사용합니다.
앱·PostgreSQL·Kafka 점검은 [로컬 준비 상태 절차](../operations/local-readiness-and-restore.md)를
따라 실행합니다. 실제 운영 DB와 credential은 사용하지 않습니다.

이전 스키마 검증은 별도의 폐기 가능한 DB에서 진행합니다.

1. PR #35 병합 커밋 `28c6526`의 애플리케이션으로 V19까지 적용하고 합성 가맹점,
   주문, membership과 감사 행을 준비합니다. 버전과 표별 행 수·참조 관계를 기록합니다.
2. 같은 검증 DB에 현재 대상 커밋의 Flyway를 실행합니다. V20 성공, 기존 행 보존,
   초대 테이블과 감사 action 제약을 확인합니다. 앱 기동 점검 중에는 외부 전송과
   scheduler를 비활성화합니다.
3. [복원 리허설](../operations/local-readiness-and-restore.md#복원-리허설)은 별도로 실행하고,
   대상 DB·소요 시간·대표 행 비교·앱 health 결과를 기록합니다.

## 3. 결과와 정리

전체 suite, Compose readiness, V19 → V20 업그레이드, 복원은 별도 결과로 남깁니다.
실패 시 최초 실패 클래스·명령·정제한 로그와 재실행 결과를 함께 기록합니다.
이번 검증에서 생성한 컨테이너와 새로 내려받은 이미지의 ID를 전후 대조해 정리합니다.
기존 컨테이너·이미지·볼륨은 보존하며 Docker 전체 prune을 사용하지 않습니다.
