# 가맹점 수신처·credential 참조 로컬 검증 계획

> 아래는 당시의 단독·결합 검증 계획입니다. PR 병합 후 현재 main에서 관련 통합 테스트와
> V14→V15→V16 기존 데이터 업그레이드를 실행한 결과는 [Docker 후속 검증](docker-backlog-test-report.md)에 있습니다.
> 과거 개별 branch head의 재실행 결과와는 구분합니다.

PR #24가 반영된 `main` `6c18647`에서 독립적으로 분기한 두 작업을 대상으로 합니다.
아래 결과는 실행 전입니다. 이 문서에는 검증 항목과 재현 절차를 기록합니다.

| 작업 | 원격 브랜치 | 변경 경계 | 마이그레이션 |
|---|---|---|---|
| A. 정산 알림 수신처 참조 | `codex/dev-notification-tenant-recipient` | notification 모듈, 가맹점 범위에서 활성 수신처의 불투명 참조 조회 | V15 |
| B. 사업자 credential 참조 | `codex/dev-merchant-credential-reference` | merchant 모듈, 가맹점·provider·환경 범위의 활성 연결 참조 조회 | V16 |

운영 DB에는 **V15 → V16 순서**로 적용합니다. V16 브랜치의 단독 테스트는 별도
Testcontainers DB에서 진행하고, 병합 및 기존 DB 업그레이드는 V15가 적용되는 순서를 유지합니다.
발송 어댑터 연결, 실제 provider 호출, 실제 credential·수신처 값은 이 검증 범위에 포함하지 않습니다.

## 테스트 PC 준비

Java 21, Git, Docker daemon, Python 3과 Gradle 배포본·테스트 이미지에 접근할 수 있는 환경이 필요합니다.
PostgreSQL 16과 Kafka 컨테이너는 통합 테스트가 자동으로 시작합니다.
기존 Compose 데이터베이스는 새 마이그레이션 및 테스트 fixture에서 분리합니다.

```bash
git fetch origin
java -version
docker info
python3 --version
git worktree add --detach ../commerce-test-recipient origin/codex/dev-notification-tenant-recipient
git worktree add --detach ../commerce-test-credential origin/codex/dev-merchant-credential-reference
git worktree add --detach ../commerce-test-combined 6c18647
```

## 작업 단위 검증

각 worktree에서 `git rev-parse HEAD`로 테스트 대상을 기록합니다.
`test`는 integration 태그를 제외합니다. 새 DB 동작과 제약 검증은 `integrationTest`에서 확인합니다.

| 작업 | 단위·모듈 경계 | PostgreSQL 통합에서 확인할 결과 |
|---|---|---|
| A | 호출자가 권한을 이미 확인하는 내부 설정 API인지, 전송 포트와 수신처 조회의 책임이 분리되는지, notification 모듈 경계 유지 | 미설정·활성 조회, 같은 UUID의 가맹점별 격리, 폐기·교체 후 이전 참조 무효, 중복·동시 등록에서 한 건만 성공, 실제 전송 비활성 |
| B | 외부 입력으로 credential 경로를 만들지 않는지, 조회가 가맹점·provider·환경을 모두 사용하며 불투명 UUID만 반환하는지, merchant 모듈 경계 유지 | 미등록·대기·비활성·정지 가맹점·다른 provider/환경 차단, 활성 전환과 비활성 처리, 타 가맹점의 변경 차단, 동일 provider·환경의 동시 등록 한 건 |

```bash
# A worktree
./gradlew --no-daemon --stacktrace test --tests '*ModulithArchitectureTest'
./gradlew --no-daemon --no-parallel --stacktrace integrationTest --rerun-tasks \
  --tests 'io.github.gseobi.commerce.orchestration.notification.service.TenantNotificationRecipientBindingIntegrationTest'

# B worktree
./gradlew --no-daemon --stacktrace test \
  --tests '*ModulithArchitectureTest' \
  --tests 'io.github.gseobi.commerce.orchestration.merchant.api.ProviderCredentialScopeTest'
./gradlew --no-daemon --no-parallel --stacktrace integrationTest --rerun-tasks \
  --tests 'io.github.gseobi.commerce.orchestration.integration.ProviderCredentialReferenceIntegrationTest'
```

필터 실행 후 해당 클래스의 JUnit XML이 존재하고 실제 실행 건수가 1건 이상인지 확인합니다.
`SKIPPED`는 통과에 포함하지 않습니다. 최초 실패는 단독 브랜치에서 재현하고,
두 브랜치에서 각각 통과한 뒤 결합 실행으로 이동합니다.

## 두 작업 결합 및 전체 회귀

`commerce-test-combined`의 분리된 HEAD에서 원격 브랜치를 순서대로 임시 병합합니다.
GitHub의 `main`이나 기존 작업 브랜치에는 이 임시 병합을 푸시하지 않습니다.

```bash
git merge --no-ff --no-edit origin/codex/dev-notification-tenant-recipient
git merge --no-ff --no-edit origin/codex/dev-merchant-credential-reference
git diff --check 6c18647..HEAD
git rev-parse HEAD
./gradlew --no-daemon --no-parallel --stacktrace clean test integrationTest --rerun-tasks
python3 scripts/test_report.py
```

| 전체 점검 | 통과 기준 |
|---|---|
| Flyway 클린 설치 | 빈 Testcontainers DB에서 V1~V16 적용 및 전체 애플리케이션 초기화 성공 |
| V14 기존 DB 업그레이드 | 폐기 가능한 별도 DB를 `6c18647`의 앱으로 V14까지 적용한 뒤 결합 빌드로 재기동. Flyway history에서 V15·V16 성공 및 순서 확인. 기존 가맹점·알림 행을 전후 대조해 상태·개수 유지 확인 |
| 가맹점 격리 및 보안 | 서로 다른 가맹점의 수신처·credential 바인딩 차단, 정지·회수 후 조회 차단, OIDC 운영자 DLQ 조회·재등록 권한과 응답 계약 유지 |
| 기존 거래·알림 | 승인→정산→알림 intent, 재전달 멱등, 롤백, tenant worker lease·retry, LEGACY 알림·Outbox 분리 회귀 |
| 결과 집계 | `test`, `integrationTest` XML 존재, 실행 테스트 수 > 0, 실패·오류·skip 0. Java·Docker 버전과 단독·결합 SHA, 최초 실패 로그, 재실행 결과 기록 |

업그레이드 확인 시 두 실행에서 같은 검증 DB를 지정하되 DB 호스트·포트는 기존 DB와
다르게 설정합니다. 앱은 `APP_SECURITY_MODE=disabled`와 별도 서버 포트로 띄우고
`APP_OUTBOX_SCHEDULER_ENABLED=false`를 적용합니다. DB의 `flyway_schema_history`와
앱 시작 로그를 함께 확인합니다. 테스트 리포트는 `build/reports/tests/`에 있으며,
원격 PR 테스트를 시작할 때는 이 계획과 로컬 실행 결과를 첨부합니다.
