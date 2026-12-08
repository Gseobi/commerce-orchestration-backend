# V26 회귀 검증 보고서

> 아래 첫 기록은 앞선 CI 기반 확인 당시의 이력입니다. 이 PC의 실제 재실행 결과는
> [PC 로컬 재검증](#pc-로컬-재검증-2026-12-08-kst)에 별도로 기록합니다.

- 확인일은 2026-12-08(KST)입니다.
- 대상은 PR #57을 병합한 `main`의 `2b11c6f3ce98902d3cee2fec49afb6a35bc770a1`입니다.
- 병합 커밋과 PR #57 head의 Git tree가 모두 `4d6bf9e0d08abddcb43ca9ec46cf5739625b33cd`임을 확인했습니다. 아래 자동 테스트 수치는 동일 소스에 대한 PR #57 실행 기록입니다.

| 검증 | 결과 | 근거 |
|---|---|---|
| Gradle 기본 테스트 | 31 suites, 196개 통과. 실패·오류·스킵 0 | [PR #57 CI](https://github.com/Gseobi/commerce-orchestration-backend/actions/runs/48021558421) |
| PostgreSQL·Kafka Testcontainers | 25 suites, 179개 통과. 실패·오류·스킵 0 | 같은 CI의 `integrationTest` 로그 |
| 현재 실행 환경의 Gradle 재실행 | 테스트 시작 전 중단 | Wrapper의 Gradle 9.4.1 다운로드에 `java.net.SocketException: Network is unreachable` 발생 |
| PC Docker Desktop 전체 회귀와 Compose 준비 상태 | 미실행 | 현재 세션에 Docker CLI·소켓과 PC 접속 경로가 없음 |
| 별도 V19→V20 이전 데이터 업그레이드와 백업·복원 리허설 | 미실행 | [로컬 검증 계획](v20-docker-regression-plan.md) 및 [복원 절차](../operations/local-readiness-and-restore.md) |

CI 통합 테스트는 주문 요청의 중복 방지, 재고 예약 경합·부분 실패 롤백, V25→V26 업그레이드,
검증된 승인·최종 미승인·미확정 결과에 따른 재고 처리와 같은 PostgreSQL 경로를 포함합니다.
Kafka 기반 정산과 Outbox·알림 회귀도 같은 suite에 포함됩니다.

## Docker Desktop에서 남은 검증

Java 21과 Docker Desktop이 활성화된 PC의 저장소에서 별도 worktree를 사용합니다.

```bash
git fetch origin main
git worktree add --detach ../commerce-v26-local-check 2b11c6f3ce98902d3cee2fec49afb6a35bc770a1
cd ../commerce-v26-local-check
git rev-parse HEAD
docker info --format '{{.ServerVersion}}'
docker image ls --no-trunc --format '{{.ID}}' | sort -u > /tmp/commerce-v26-images-before.txt
./gradlew --no-daemon --no-parallel clean test integrationTest --rerun-tasks --stacktrace
python3 scripts/test_report.py
```

Compose 준비 상태와 복원은 [로컬 운영 절차](../operations/local-readiness-and-restore.md)를
따라 별개로 기록합니다. 테스트 종료 후 이번에 시작한 컨테이너만 내리고, 이미지 목록을
실행 전과 비교해 이번 검증에서 받은 이미지 ID만 제거합니다. 기존 컨테이너·볼륨·이미지는
보존합니다. 이번 세션에서는 Docker 리소스를 만들지 않았습니다.

## PC 로컬 재검증 — 2026-12-08 KST

### 로컬 실행 환경과 저장소

- 대상: `3664f94a235ac77e85d3538c3d74d24bd7c02336` (`origin/main`, PR #57·#58 병합 후).
- 기존 checkout: `/Users/gseobi/workspace/commerce-orchestration-backend`, clean `main`.
  fetch 전 HEAD는 `073b95a327e733fa7310fe9c2184d6ed00acc78d`이며 원래 checkout의 HEAD와 파일은 보존했습니다.
- 별도 worktree: `/Users/gseobi/.codex/worktrees/local-regression/commerce-orchestration-backend`.
- 보고서 branch: `codex/dev-docs-local-regression`. 제품 코드·설정·CI·테스트 변경 없음.
- `docker context show`: `desktop-linux`; Docker Engine server `29.10.1`, linux/aarch64.
- `docker compose version`: `v5.8.1`; `java -version`: Corretto OpenJDK `21.0.10`.
- 기본 sandbox의 `git fetch --prune origin`은 `cannot open '.git/FETCH_HEAD': Operation not permitted`로 실패했습니다.
  권한 확장 재실행은 성공했고 최신 main이 마지막 확인 SHA와 일치했습니다.
- 기본 sandbox의 `docker info`는 `permission denied while trying to connect to the docker API at unix:///Users/gseobi/.docker/run/docker.sock`로 실패했습니다.
  권한 확장 재실행은 성공했습니다. daemon 미가동 문제가 아니었습니다.

실행 명령:

```bash
git status --short --branch
git fetch --prune origin
git log --oneline -5
git rev-parse origin/main
docker context show
docker info
docker compose version
java -version
git worktree add /Users/gseobi/.codex/worktrees/local-regression/commerce-orchestration-backend -b codex/dev-docs-local-regression origin/main
```

### 사용 완료 원격 브랜치 정리

`git for-each-ref --merged=origin/main --format='%(objectname) %(refname:strip=3)' 'refs/remotes/origin/codex/dev-*'`로
57개를 재산정했습니다. 각 tip에 `git merge-base --is-ancestor <sha> origin/main`을 적용하고,
삭제 직전 `git ls-remote --heads origin`의 SHA와 후보 SHA가 모두 일치함을 확인했습니다.

각 branch에 `--force-with-lease=refs/heads/<branch>:<sha>`를 붙인
`git push --atomic origin ... :refs/heads/<branch> ...`로 삭제했습니다.
이 lease는 삭제 시 tip 변경을 거부하기 위한 것으로 기존 branch history를 갱신하지 않습니다.
명령 exit 0, 57개 삭제 성공. 이후 `git ls-remote --heads origin`과 `git fetch --prune origin` 재확인:

| 보존 branch | SHA |
|---|---|
| main | `3664f94a235ac77e85d3538c3d74d24bd7c02336` |
| development | `156fe6e277ba547240318feae4c20bdbc93fef6a` |

삭제 당시 미병합 `codex/dev-*` branch는 없었습니다. 로컬 branch는 삭제하지 않았습니다.
이번 보고서 branch는 이 정리 이후 새로 push합니다. `gh`는 설치되어 있지 않았으나 Git HTTPS push 인증은 정상 작동했습니다.

### 전체 회귀 테스트와 CI baseline

```bash
./gradlew --no-daemon --no-parallel clean test integrationTest --rerun-tasks --stacktrace
python3 scripts/test_report.py
python3 -m unittest discover -s scripts -p test_ci_scope.py
./gradlew --no-daemon --no-parallel bootJar
```

| 이번 PC 실행 | Suites | Tests | Passed | Failures | Errors | Skipped | XML suite time |
|---|---:|---:|---:|---:|---:|---:|---:|
| test | 31 | 196 | 196 | 0 | 0 | 0 | 19.485s |
| integrationTest | 25 | 179 | 179 | 0 | 0 | 0 | 54.815s |

전체 Gradle command는 `BUILD SUCCESSFUL in 1m 31s`, XML 집계 exit 0.
CI scope Python 테스트 10개 PASS. 현재 앱 `bootJar`도 PASS입니다.
compileJava/compileTestJava의 unchecked 경고와 JVM CDS 경고가 있었지만 테스트 실패는 없었습니다.
XML suite time은 합계이며 wall time이나 성능 비교 수치가 아닙니다.

이전 [PR #57 CI run 48021558421](https://github.com/Gseobi/commerce-orchestration-backend/actions/runs/48021558421)은
API로 `completed/success`, head `39009b1521e0149483ab9e73aa5f1a6302ddada5`를 재확인했습니다.
그 CI의 196/179건은 앞선 기록이며 위 표는 이번 PC에서 새로 생성된 XML 결과입니다.
`git diff 39009b1 3664f94 --stat`의 차이는 README와 Markdown 문서 4개뿐입니다.
현재 `.github/workflows/ci.yml`의 scope 선택/통합 테스트 경로는 변경하지 않았습니다.
보고서 PR은 docs-only라 workflow `paths-ignore` 대상이며 새 CI 전체 실행을 주장하지 않습니다.

### Compose 준비 상태

자동 승인 검토는 최초 Compose 시작을 고정 컨테이너 이름·포트·영속 볼륨 충돌 위험으로 거부했습니다.
추가 `docker ps -a`, `docker volume ls`, `lsof -nP -iTCP:5432 -iTCP:9092 -sTCP:LISTEN`에서
해당 이름의 컨테이너·포트 리스너와 `cob-local-regression_postgres_data`가 없음을 확인한 뒤 재시도는 승인·성공했습니다.
기존 `commerce-orchestration-backend_postgres_data`는 사용하지 않았습니다.

```bash
docker compose -p cob-local-regression up -d postgres kafka
docker compose -p cob-local-regression ps
docker compose -p cob-local-regression logs postgres kafka --tail=10
COMPOSE_PROJECT_NAME=cob-local-regression LOCAL_HTTP_PORT=18080 ./scripts/check-local-readiness.sh
```

현재 `bootJar`를 `SPRING_PROFILES_ACTIVE=local APP_SECURITY_MODE=disabled`로 18080에서 실행했습니다.
모든 앱은 Outbox scheduler, tenant settlement/notification worker, notification retry scheduler를 끄고
payment provider mock을 유지했습니다. readiness 출력:

```text
OK PostgreSQL
OK Flyway V26
OK Kafka
OK application health
```

PostgreSQL `16.13`, Kafka `3.8.0` 모두 healthy. 실제 운영 DB·credential·외부 전송은 사용하지 않았습니다.

### V19→V20 업그레이드

[계획](v20-docker-regression-plan.md)과 [운영 절차](../operations/local-readiness-and-restore.md)를 따랐습니다.
`git archive 28c6526`으로 임시 소스를 준비하고 해당 앱을 `bootJar`로 빌드했습니다.
정확한 이전 SHA는 `28c6526cc683efcf19b02bb4bfbb278466cc6be9`입니다.

이번 Compose의 새 DB `cob_upgrade`에 이전 앱을 18081에서 부팅해 Flyway V19를 확인했습니다.
합성 merchant/store 각 1행, membership/audit 각 1행, 주문 2행(TENANT 1·LEGACY 1),
tenant settlement/Outbox 각 1행을 SQL로 넣었습니다.
현재 앱에 `--spring.flyway.target=20`을 전달해 같은 DB를 V20으로 올리고 health UP을 확인했습니다.
표별 행 수와 merchant/order 참조 및 상태가 이전과 일치했습니다.
`merchant_membership_invitations` 존재, `INVITATION_ACCEPTED` audit 삽입 성공,
`INVALID` action 삽입의 `ck_membership_audit_action` 위반을 확인했습니다.
이후 target 옵션 없이 현재 앱을 부팅해 V26까지 적용했습니다.

### 백업·복원 리허설

원본 `cob_upgrade`(V26)를 custom dump하고 빈 새 DB `cob_restore`에 복원했습니다.
실제 명령 형태는 다음과 같습니다. 비밀번호와 접속 문자열은 출력하지 않았습니다.

```bash
docker exec -i commerce-orchestration-postgres pg_dump -U commerce -d cob_upgrade -Fc > /private/tmp/cob-verification/synthetic.dump
docker exec -i commerce-orchestration-postgres pg_restore -U commerce -d cob_restore --exit-on-error --no-owner < /private/tmp/cob-verification/synthetic.dump
```

원본/복원본의 행 수, tenant order-settlement-Outbox의 가맹점/주문 연결·상태,
Flyway history(version/checksum/success 등), FK 정의와 validated 상태를 비교했습니다.
정렬은 `conrelid::regclass::text, conname`을 사용했습니다.
복원 앱 18082의 health UP 및 대표 LEGACY 읽기 `GET /api/orders/902` HTTP 200과 orderId=902를 확인했습니다.
읽기는 local demo 모드의 합성 사용자 토큰을 메모리에서만 발급·사용했고 출력·저장하지 않았습니다.
이 결과는 실제 IdP 인증이나 tenant OIDC 읽기 검증으로 확대하지 않습니다.

실제 결과:

```text
PASS pg_restore 0.257s; counts/tenant references/states/Flyway history/FK definitions equal; restored app health UP; GET /api/orders/902 HTTP 200
merchants|1
orders|2
settlements|1
outbox|1
memberships|1
audit|2
901|901|CREATED|901|901|REQUESTED|901|901|READY
```

실패와 재실행:

1. 최초 FK 비교는 `conrelid::regclass`의 DB별 OID 정렬 차이로 assertion 실패했습니다.
   문자열 정렬로 정의가 같음을 확인하고 새 테스트 DB에서 전체 리허설을 재실행했습니다.
2. disabled 모드에서 `/api/orders/902`를 읽어 401을 받았습니다. 이 모드는 health 외 경로를 차단하는 설계입니다.
   복원 앱을 local demo 인증으로 실행하도록 수정했습니다.
3. 중간 재시도는 종료된 PID를 정리하는 명령이 실패해 수정 단계가 건너뛰어져 중단했습니다.
   수정 단계를 분리한 후 두 테스트 DB를 새로 만들어 전체 리허설을 다시 실행했습니다.
4. 인증된 읽기는 HTTP 200이었으나 검증 코드가 응답의 `orderId` 대신 `id`를 검사해 KeyError가 발생했습니다.
   실제 DTO 필드로 수정하고 새 DB에서 전체 리허설을 다시 실행했습니다.
   최종 업그레이드·복원·앱 읽기는 모두 PASS입니다. 제품 코드는 변경하지 않았습니다.

### Docker 리소스 정리

`docker compose -p cob-local-regression down -v` 성공. 이번 Compose 컨테이너 2개와 전용 network·새 PostgreSQL 볼륨 및 Kafka 익명 볼륨 3개를 정리했습니다. Testcontainers 컨테이너는 자동 정리됐습니다. 최종 컨테이너 0개. 실행 전후 CLI 이미지 ID 13개가 동일하여 새 이미지 0개, 이미지 삭제 0개입니다(Docker info 최초 Images는 14로 표시됐으나 ID 목록은 13개). 기존 볼륨 24개 모두 보존되고 최종 목록도 동일합니다. `prune`은 실행하지 않았습니다.

### 미실행 항목과 남은 TODO

- kafka-ui는 요청된 PostgreSQL/Kafka readiness 범위에 필요 없어 시작하지 않았습니다.
- 운영용 RPO/RTO, 실제 백업 저장소 정책, 실제 IdP·외부 제공자 전송은 검증 범위 밖입니다.
- 보고서 PR의 검토·병합은 사용자에게 남깁니다. 자동 병합하지 않습니다.
- 실행 로그·dump·임시 이전 앱 소스는 `/private/tmp/cob-verification`에 있으며 커밋하지 않습니다.
- 제안/사용 commit message: `docs: record PC regression and isolated restore verification`.

### 삭제한 원격 branch와 확인 SHA

| branch | 삭제 직전 확인 SHA |
|---|---|
| `codex/dev-admin-tenant-dlq-read` | `8d9f7cff051032aafa1c1856b48cbbc63854a7c2` |
| `codex/dev-admin-tenant-settlement-recovery` | `2ea1c0518df4f63e50af0202bcb899568d2db283` |
| `codex/dev-audit-tenant-payment-trace` | `3ecc81d9512aca735b12dc199a9c0863d431a1bc` |
| `codex/dev-catalog-tenant-sku` | `2d011ccda96909a3f43d72e3582a2bc72ade1856` |
| `codex/dev-ci-change-scope` | `f95d7623aecd514fa0d0c9b28779b1dc91d85da3` |
| `codex/dev-docs-catalog-inventory-contract` | `312f8caa0ff392ad1a15a2456d00b6a00a1e1d58` |
| `codex/dev-docs-current-guides` | `48dc35f5f45c4063bd1ad6cf7a4db58ac143ddd7` |
| `codex/dev-docs-current-state-audit` | `358d6ba2a0fd2125574cb969b19d64e9cb8b1e59` |
| `codex/dev-docs-p1-ci-baseline` | `85357f358707f85db7460ba3ee1691b30c79a15b` |
| `codex/dev-docs-parallel-local-validation` | `95697b15ed987990a89247d7359b2ecd4a2fa0c6` |
| `codex/dev-docs-product-ax-verification` | `5c14622411fc4618c455b65b9c248aad29373b23` |
| `codex/dev-docs-saas-progress` | `404f3e7673e766f266fe92b9b293d768c72acdcc` |
| `codex/dev-docs-shipping-entry-gates` | `45d1a4ebf048a320ee0f6750ede404b8fe597551` |
| `codex/dev-docs-tenant-invitation-contract` | `bad3eb65ba454c452aa4827fddc2162358e1da87` |
| `codex/dev-docs-tenant-payment-provider-contract` | `7b1ea0e3598582f6ac7a90c5ad192370645349fe` |
| `codex/dev-docs-tenant-settlement-demo` | `b1a2788cf20197c9a299f226fcf032cdb028936e` |
| `codex/dev-docs-tenant-shipping-contract` | `117c8b92ff8fee0552e7eeeca99e717f3f52e9b4` |
| `codex/dev-docs-v20-docker-verification` | `f65236ce1ba6a6ab6bcac572595a34bf5d934381` |
| `codex/dev-inventory-tenant-stock` | `c3a0048780370b5d4eee6e337e373b3aa9b7862f` |
| `codex/dev-merchant-credential-reference` | `5f4abbbe9ac1f42ad280ea77f1cec9faea170450` |
| `codex/dev-merchant-foundation-core` | `2350392b1e53107a303e104cced4b6074f1ed6b6` |
| `codex/dev-merchant-invitation-cancel` | `a3bb3249438b94542d2eb706b7f6ad49d4388064` |
| `codex/dev-merchant-membership-access` | `8a46469fc2a2ce371c58d99e573d3eb92a3d6e29` |
| `codex/dev-merchant-membership-invitations` | `12548ffaca054dcb15c393da366a0f4ac961cfdf` |
| `codex/dev-merchant-membership-lifecycle` | `96c20fa7b59b312a7c30b50fe874a89d3e9eba86` |
| `codex/dev-merchant-tenant-http-access` | `eab2e65bf45f8db72b8cbc241730828c6a45e3e5` |
| `codex/dev-notification-tenant-delivery-design` | `856ca7e4aa060c721c0eaece1caa47769a9cceaa` |
| `codex/dev-notification-tenant-intent` | `fca36f56c99246aada5e88266b021c43f2124b78` |
| `codex/dev-notification-tenant-manual-review` | `3a9f0d8490a54b29f8aaa1c7774172709ef7a3a7` |
| `codex/dev-notification-tenant-recipient` | `9982c6e20b14ea12f2137a3f6f1723ee583c3b0c` |
| `codex/dev-notification-tenant-recipient-delivery` | `96681232c0d8650ac38c95e765e1d953eee215a0` |
| `codex/dev-notification-tenant-template` | `e677e8585b090fbbc1b796cc4d233d7c52a2c219` |
| `codex/dev-notification-tenant-worker` | `dabae8982122a624cc4ef4556295d86ba14ffd29` |
| `codex/dev-ops-local-readiness` | `99a0569db04935091355548c2d0c6ea1dac2240c` |
| `codex/dev-orchestration-tenant-downstream-status` | `11983b14253f8de86fad2a7c2d5ca5af17a663d4` |
| `codex/dev-order-tenant-create-idempotency` | `f8dc2a38de1f178eab958ff5a4198bbcb0bb069a` |
| `codex/dev-order-tenant-inventory-reservation` | `365232dd7fc683a556ffc2deef06310b154de587` |
| `codex/dev-order-tenant-line-snapshots` | `f6f5306082696e71dd68494d5a8169e68054407f` |
| `codex/dev-order-tenant-read-boundary` | `53395c20e91f98481420e8a9b617bf96956f6f2c` |
| `codex/dev-order-tenant-write-boundary` | `58ed40b35ef89eacc251b6681e042190c22761cd` |
| `codex/dev-outbox-saas-boundary-hardening` | `9efe266f52f8ead15654ccfcfe841e9fa9f1bad2` |
| `codex/dev-outbox-tenant-dead-letter` | `d307094af342b9717f0fcb263e030acd7cce3eaa` |
| `codex/dev-payment-line-order-outcomes` | `39009b1521e0149483ab9e73aa5f1a6302ddada5` |
| `codex/dev-payment-tenant-approval` | `740fa13569bff94103fed47b7e021b77def979de` |
| `codex/dev-payment-tenant-capability` | `1c0805856c3a226fca5f5db77ee4c9fd03db73be` |
| `codex/dev-payment-tenant-preparation` | `cfb842dd1435dec9c59d124069ba620803c2378a` |
| `codex/dev-payment-tenant-request-binding` | `ea1f378dfe57bda1282a6b354aba00d5017e05e7` |
| `codex/dev-security-invitation-accept` | `d09e161f34a0f8a9b427aa58752212af06ab747e` |
| `codex/dev-security-oidc-design` | `d5af9f7c44f90f813c4cf458b0f0d0ba7d2cdc69` |
| `codex/dev-security-oidc-resource-server` | `bdbde019b328ec401aee76ccf39f4f8b661352d8` |
| `codex/dev-security-tenant-dlq-http` | `3d87d909f60db3bab7dabfe43072472418efcd4f` |
| `codex/dev-security-tenant-notification-review` | `fba9433fc7e7371699a7170de8301401a63aad08` |
| `codex/dev-security-tenant-onboarding-design` | `faeaa20d90c72078d27220b82e5b67c315d51286` |
| `codex/dev-security-tenant-order-cancel` | `0eb71d640bc2feaa85deae5401e26175d4012773` |
| `codex/dev-security-tenant-order-create` | `871b03b2478ce280edba9ada113ddb211c93b0a1` |
| `codex/dev-security-tenant-order-read` | `5efb8beb67067ad8d8e3b3d715d0e2988ca00e90` |
| `codex/dev-tenancy-ownership-migration` | `0633819aac2c0d8f4b76958acb064b7d33f0e7f3` |
