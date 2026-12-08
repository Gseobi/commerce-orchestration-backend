# 과거 Docker 대기 항목 후속 검증

- 확인일: 2026-12-08 KST.
- 대상: PR #59 병합 후 `main`, `ccb0ce186684f78ae6ca44671d5ea05c825f0b84`.
- branch: `codex/dev-docs-docker-backlog`.
- worktree: `/Users/gseobi/.codex/worktrees/local-regression/commerce-orchestration-backend`.
- 기존 checkout의 `main` HEAD `073b95a`와 파일은 보존했습니다. 작업 전 미커밋 변경은 없었습니다.
- `git diff 3664f94 origin/main --stat`는 PR #59 보고서 1개뿐입니다. 이번에도 문서만 변경합니다.

## 과거 Docker 대기 항목 대조

| 이전 근거 | 이번 확인과 처리 |
|---|---|
| [V26 보고서](v26-regression-test-report.md)의 Docker 부재로 인한 전체 회귀·Compose 미실행 | PR #59에서 PC 실행 완료. 이번 최신 main에서도 전체 suite와 readiness를 새로 실행해 PASS |
| [V20 계획](v20-docker-regression-plan.md)의 V19→V20 및 백업·복원 | PR #59의 실제 앱 업그레이드·dump/restore·인증된 읽기 PASS 기록으로 해소. 이번에 동일 복원을 중복 실행하지 않음 |
| [수신처·credential 계획](tenant-parallel-local-test-plan.md)의 통합 테스트와 결합 회귀 | 병합된 현재 main에서 관련 클래스 및 전체 suite 실행 확인 |
| 같은 계획의 V14 기존 데이터 → V15 → V16 업그레이드 | 이번에 지정된 V14 앱 `6c18647`과 새 합성 DB를 사용해 순차 적용·기존 행 보존 확인 |
| [배송 착수 기준](tenant-shipping-entry-gates.md)의 현재 주문 경계 | 지정된 5개 클래스의 실제 XML·0 failure/error/skip 확인. 배송 모델·출고 할당·주소 저장은 구현 완료로 간주하지 않음 |
| V26 보고서에서 시작하지 않았던 Kafka UI | 이번 Compose 전체 시작과 HTTP 200 확인 |

과거 계획의 개별 feature branch/임시 결합 커밋을 다시 만들지는 않았습니다.
이미 병합된 누적 main을 검증했으며, 그 결과를 과거 PR head의 재실행으로 표시하지 않습니다.
`docs/verification`, `docs/operations`, `docs/productization`, `docs/test-report.md`의 Docker/미실행 기록을 대조했습니다.
운영 DB 적용, 참고 SQL의 수동 변경 예시, 실제 IdP·PG·택배사, 미구현 기능은 Docker 가동만으로 해소되는 항목이 아닙니다.

## 실행 환경과 명령

Docker context `desktop-linux`, server `29.10.1 linux/aarch64`, Compose `v5.8.1`, Java Corretto 21.0.10.
Docker 서버 접근 성공. 기존 컨테이너 0개 및 5432/9092/8085 포트 미사용을 확인했습니다.
기존 PostgreSQL 볼륨 대신 새 `cob-docker-backlog_postgres_data`를 사용했습니다.

```bash
git status --short --branch
git fetch --prune origin
git switch -c codex/dev-docs-docker-backlog origin/main
git rev-parse HEAD
docker context show
docker info --format '{{.ServerVersion}} {{.OSType}}/{{.Architecture}}'
lsof -nP -iTCP:5432 -iTCP:9092 -iTCP:8085 -sTCP:LISTEN
./gradlew --no-daemon --no-parallel clean test integrationTest --rerun-tasks --stacktrace
python3 scripts/test_report.py
python3 -m unittest discover -s scripts -p test_ci_scope.py
./gradlew --no-daemon --no-parallel bootJar
```

## 전체 회귀 및 계획별 실행 증거

| Profile | Suites | Tests | Passed | Failures | Errors | Skipped | XML suite time |
|---|---:|---:|---:|---:|---:|---:|---:|
| test | 31 | 196 | 196 | 0 | 0 | 0 | 24.199s |
| integrationTest | 25 | 179 | 179 | 0 | 0 | 0 | 54.759s |

Gradle `BUILD SUCCESSFUL in 1m 35s`, XML 집계 exit 0, CI scope Python 테스트 10개 PASS.
`bootJar` PASS. 실패·오류·스킵 없음. unchecked/JVM CDS 경고는 기존과 동일합니다.
시간은 XML 합계와 wall time을 구분하며 성능 개선 근거로 쓰지 않습니다.

아래는 전체 suite에 포함된 실행입니다. 별도 실행 건수로 전체 375개에 다시 더하지 않습니다.

| 과거 계획의 클래스 | 실제 테스트 수 | 결과 |
|---|---:|---|
| `ModulithArchitectureTest` | 1 | PASS |
| `TenantNotificationRecipientBindingIntegrationTest` | 3 | PASS |
| `ProviderCredentialReferenceIntegrationTest` | 3 | PASS |
| `OidcApplicationIntegrationTest` | 30 | PASS |
| `TenantOrderCommandIntegrationTest` | 17 | PASS |
| `TenantPaymentPreparationIntegrationTest` | 11 | PASS |
| `TenantPaymentApprovalRequestIntegrationTest` | 2 | PASS |
| `TenantPaymentApprovalIntegrationTest` | 18 | PASS |
| `TenantSettlementLeaseIntegrationTest` | 9 | PASS |

- 수신처·credential은 가맹점/환경 격리와 동시 등록을 포함한 PostgreSQL fixture 검증입니다.
- 승인·lease 클래스는 `scripts/demo-tenant-settlement.sh`가 선택하는 클래스와 같습니다.
  script 자체를 추가 실행하지 않고 전체 실행 XML을 확인했습니다.
- HTML: `build/reports/tests/test`, `build/reports/tests/integrationTest`.
- XML: `build/test-results/test`, `build/test-results/integrationTest`.

## V14 → V15 → V16 기존 데이터 업그레이드

[계획](tenant-parallel-local-test-plan.md)이 지정한 이전 앱의 정확한 SHA는
`6c1864743e06c0c09313468e391fe21fa99fcf5c`입니다.

```bash
mkdir -p /private/tmp/cob-docker-backlog/v14
git archive 6c18647 | tar -x -C /private/tmp/cob-docker-backlog/v14
# 위 이전 소스 디렉터리에서 실행
./gradlew --no-daemon --no-parallel bootJar
# 현재 worktree에서 실행
docker compose -p cob-docker-backlog up -d
python3 /private/tmp/cob-docker-backlog/upgrade.py
```

임시 검증 스크립트는 이번 PostgreSQL에 새 DB `cob_v14_upgrade`를 만들었습니다.
이전 jar를 `java -jar <V14 jar> --server.port=18083`으로 실행해 V14·health UP을 확인했습니다.
합성 merchant/store/order/settlement/notification 각 1행을 넣었습니다.
notification은 tenant merchant/order/settlement를 참조하고 `READY`/`SETTLEMENT_REQUESTED` 상태입니다.

같은 DB에 현재 jar를 `--spring.flyway.target=15`, `--spring.flyway.target=16`으로 각각 부팅하고 종료했습니다.
각 단계에서 성공한 마지막 버전을 확인하고 merchant와 notification의 행 수·ID·상태·참조를 비교했습니다.
V15에서 불투명 수신처 참조 1행, V16에서 합성 provider의 SANDBOX ACTIVE credential 참조 1행을 추가했습니다.
마지막으로 target 옵션 없이 현재 앱을 부팅해 V26까지 적용하고 기존 행과 새 참조가 보존됐음을 확인했습니다.
실제 credential/수신 주소/외부 연결은 사용하지 않았습니다.

모든 앱은 local profile, disabled security, 별도 포트 및 테스트 DB를 사용했고,
Outbox scheduler·tenant settlement/notification·notification retry scheduler는 비활성화했습니다.
DB credential과 token을 출력하거나 커밋하지 않았습니다.

```text
V14 (6c18647) -> V15 -> V16 -> V26: PASS; merchant/notification IDs, counts, statuses and references preserved; V15 recipient/V16 credential rows preserved; Kafka UI HTTP 200
901|upgrade|ACTIVE
901|901|901|READY|901|SETTLEMENT_REQUESTED|synthetic
OK PostgreSQL
OK Flyway V26
OK Kafka
OK application health
```

## Compose 준비 상태와 Kafka UI

```bash
docker compose -p cob-docker-backlog ps
docker compose -p cob-docker-backlog logs postgres kafka --tail=8
COMPOSE_PROJECT_NAME=cob-docker-backlog LOCAL_HTTP_PORT=18080 ./scripts/check-local-readiness.sh
curl --fail --silent --output /dev/null --write-out 'Kafka UI HTTP %{http_code}\n' http://127.0.0.1:8085
```

현재 앱을 별도 새 Compose DB `commerce_orchestration`과 18080에서 실행했습니다.
PostgreSQL 16.13·Kafka 3.8.0 healthy, Kafka UI v0.7.2 Up/HTTP 200,
PostgreSQL/Flyway V26/Kafka/application health 모두 PASS입니다.
Kafka UI는 화면 HTTP 응답과 서비스 시작을 확인했으며 모든 UI 기능을 인수 검증한 것은 아닙니다.

## 발견 사항과 정리

PostgreSQL 로그에 폐기된 `cob_restore`로의 연결 시도가 반복됐습니다.
`ps -axo pid,command`와 이전 리허설 로그를 대조해 이전 실패에서 남은 demo 앱 PID 4308을 확인했습니다.
그 프로세스만 `kill -TERM 4308`로 종료했습니다. 제품 코드나 기존 DB를 바꾸지 않았습니다.
이번 전체 회귀·업그레이드·readiness에는 실패나 재실행이 없었습니다.

```bash
docker inspect --format '{{.Id}} {{index .Config.Labels "com.docker.compose.project"}} {{json .Mounts}}' commerce-orchestration-postgres commerce-orchestration-kafka commerce-orchestration-kafka-ui
docker compose -p cob-docker-backlog down -v
```

Compose 컨테이너 3개·전용 network·이번 프로젝트의 신규 볼륨 정리 완료. 최종 컨테이너 0개, 이미지 ID 13개·기존 볼륨 24개가 실행 전과 동일. 새 이미지 다운로드·삭제 0개. 검증용 jar 프로세스 0개. prune 미실행.

## CI 구분과 남은 범위

이번 표는 PC Docker Desktop에서 실행한 결과입니다. 이전 CI와 PR #59의 복원 결과는 별도 근거로 연결했습니다.
CI workflow와 테스트 선택 규칙은 변경하지 않았고 Python 선택 규칙 테스트 10개를 통과했습니다.
이번 PR은 Markdown 문서만 변경하므로 CI의 `paths-ignore` 대상이며 신규 전체 CI 통과로 표시하지 않습니다.

Docker 부재 때문에 남아 있던 현재 main의 검증 항목은 위 대조 범위에서 해소했습니다.
실제 운영 migration/RPO/RTO·백업 저장소·IdP·PG·알림·택배사 및 배송 출고 조건은 별도 구현/접근 권한이 필요합니다.
사용자 요청은 테스트 후속 작업이므로 새 기능은 추가하지 않았습니다.

- 실행 로그와 임시 V14 소스/검증 스크립트: `/private/tmp/cob-docker-backlog` (커밋 제외).
- 남은 TODO: 보고서 PR 검토·병합. 자동 병합하지 않습니다.
- 제안 commit message: `docs: verify deferred Docker checks on merged main`.
