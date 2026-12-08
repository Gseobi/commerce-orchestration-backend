# V27 재고 부족 임계치·감지 이력 검증

- 확인일: 2026-12-08 KST.
- Base: PR #60 병합 `main`, `bac03f742dbaa5cb41b2afb3fe3971e0ea12dab2`.
- 구현·테스트 검증 SHA: `748fff6b787f2745732aae77e3cfb874bb90b4da`.
- Branch: `codex/dev-inventory-shortage-history`. 후속 보고서 커밋은 Markdown만 변경합니다.
- 기존 checkout의 HEAD와 파일은 보존했고, 별도 worktree에서 실행했습니다.

## 변경 내용과 경계

- `TenantStockShortages` 내부 API로 등록된 재고의 가맹점·스토어·SKU별 임계치 설정/제거/조회와 bounded history 조회를 제공합니다.
- 예약으로 `available_before > threshold && available_after <= threshold`일 때 이동 ID당 감지 한 건을 기록합니다.
- 예약 잔량·이동 이력·감지는 같은 트랜잭션이며, 추가 SKU 실패·호출자 실패·감지 저장 실패 모두 롤백됩니다.
- 임계치 설정/제거는 같은 balance 행을 잠가 예약과 순서를 정합니다. 기존 SKU 정렬 순서와 조건부 재고 UPDATE는 유지합니다.
- V27은 기존 재고·이동을 보존하고 임계치/감지를 소급 생성하지 않습니다. 감지는 scoped FK와 append-only trigger로 보호합니다.
- 새 Gradle dependency, module dependency, 공개 HTTP/OpenAPI path, Kafka/Outbox 발행, 실제 채널 발송은 추가하지 않았습니다.
- 설계와 경계 결정: [내부 부족 감지 계약](../productization/tenant-stock-shortage.md).

## 실행 명령과 결과

```bash
./gradlew --no-daemon --no-parallel test --tests '*ModulithArchitectureTest' integrationTest --tests '*TenantStockShortageIntegrationTest' --rerun-tasks --stacktrace
./gradlew --no-daemon --no-parallel integrationTest --tests '*TenantStockShortageIntegrationTest' --rerun-tasks --stacktrace
./gradlew --no-daemon --no-parallel clean build integrationTest --rerun-tasks --stacktrace
python3 scripts/test_report.py
python3 -m unittest discover -s scripts -p test_ci_scope.py
git diff --check
```

첫 targeted 실행은 초기 7개 시나리오와 module boundary를 통과했습니다.
추가 경계·설정 경합을 보강한 두 번째 targeted 실행은 최종 9개를 통과했습니다.
실패 재실행이 아니라 테스트 보강 후 실행이며 최종 전체 회귀에도 9개가 포함됩니다.

| Profile | Suites | Tests | Passed | Failures | Errors | Skipped | XML suite time |
|---|---:|---:|---:|---:|---:|---:|---:|
| test | 31 | 196 | 196 | 0 | 0 | 0 | 20.232s |
| integrationTest | 26 | 188 | 188 | 0 | 0 | 0 | 59.581s |

`build`에 compile/bootJar/jar/check/test가 포함됐으며 `BUILD SUCCESSFUL in 1m 38s`입니다.
이전 baseline의 179개 integration 대비 9개 추가. Python CI scope 테스트 10개 PASS.
XML 집계 exit 0. unchecked/JVM CDS warning은 기존 baseline이며 실패로 숨기지 않았습니다.
XML suite time은 wall time 및 성능/처리량 지표와 구분합니다.

## PostgreSQL 검증 시나리오

`TenantStockShortageIntegrationTest`:

1. 경계 하향 통과 1회·동일 예약 replay·release 후 재통과·임계치 snapshot·commit 재호출·cursor.
2. 설정 시 소급 감지 없음·이미 부족한 상태의 추가 예약·0 임계치·disable 후 이력 보존.
3. 두 DB 트랜잭션의 동시 예약에서 실제 하향 통과 이동만 한 건 감지.
4. 뒤 SKU 부족 시 앞 SKU 잔량·journal·감지 롤백, 호출자 트랜잭션 실패도 함께 롤백.
5. 감지 저장을 실패시키는 fixture trigger에서 전체 잔량·journal 롤백.
6. 타 가맹점 설정/조회·직접 FK 부정, 입력 제한, history 수정·삭제 거부.
7. 임계치 미설정·Long.MAX_VALUE·재고 미등록의 동작.
8. 진행 중 예약과 임계치 변경 경합에서 이전 감지 snapshot 보존.
9. 격리 schema의 V26→V27 업그레이드에서 기존 잔량·예약 이동 보존, 소급 데이터 0건.

새 DB Flyway V1~V27과 JPA validate는 전체 integration suite에서 확인했습니다.
생성·취소·승인 적용·알림/Outbox·OIDC 및 Modulith 기존 회귀도 전체 suite에 포함됩니다.

## Docker Compose와 readiness

Docker Desktop context `desktop-linux`, server 29.10.1/linux aarch64, PostgreSQL 16.13, Kafka 3.8.0.
기존 고정 이름 컨테이너 및 5432/9092 포트가 비어 있음을 확인하고
새 `cob-stock-shortage_postgres_data`를 사용하는 별도 프로젝트에서 실행했습니다.

```bash
docker compose -p cob-stock-shortage up -d postgres kafka
docker compose -p cob-stock-shortage ps
docker compose -p cob-stock-shortage logs postgres kafka --tail=8
COMPOSE_PROJECT_NAME=cob-stock-shortage LOCAL_HTTP_PORT=18080 ./scripts/check-local-readiness.sh
docker compose -p cob-stock-shortage down -v
```

현재 bootJar를 local/disabled security, scheduler/tenant worker 비활성으로 18080에서 실행했습니다.
독립 Compose DB에 최신 migration을 적용했고 PostgreSQL·Kafka healthy 및 다음 결과를 확인했습니다.

```text
OK PostgreSQL
OK Flyway V27
OK Kafka
OK application health
```

실패/미실행: 테스트·빌드·readiness 실패 없음. Kafka UI는 이 단위가 변경하지 않아 시작하지 않았습니다.
기존 운영 DB·외부 제공자·실제 알림은 실행하지 않았습니다.

## 정리·CI·남은 범위

소유권을 확인한 이번 Compose 컨테이너 2개와 전용 network/볼륨을 정리했습니다.
Testcontainers는 자동 정리됐습니다. 전후 목록은 컨테이너 0개·이미지 ID 13개·볼륨 24개로 동일합니다.
새 이미지 다운로드·삭제 0개. prune은 실행하지 않았습니다. 앱도 정상 종료했습니다.

CI의 새 통합 테스트 소유 모듈을 등록했습니다. V27 migration 변경은 full verification 대상이며 CI 규칙을 약화하지 않았습니다.
위 표는 이번 PC 실행 결과입니다. GitHub CI 상태는 해당 PR head의 checks로 별도 확인합니다.

V27의 기존 movement unique constraint 추가는 index 생성과 table lock을 수반할 수 있습니다.
작은 격리 fixture 업그레이드 성공을 큰 운영 DB의 무중단 migration이나 rollback 검증으로 확대하지 않습니다.
운영 적용 전 데이터 규모·잠금 시간과 배포 창을 검토해야 합니다.

남은 TODO는 공개 운영 HTTP/권한 계약, 실제 부족 이벤트 전달·채널 발송, 부족 해소 알림입니다.
설정 시 이미 부족한 재고의 소급 알림과 자동 예약 만료는 이번 범위에 없습니다.
PR은 Draft로 열고 병합은 보류합니다.

- 사용 commit message: `feat: record tenant stock shortage threshold crossings`.
- 로그·임시 readiness script: `/private/tmp/cob-shortage-verification` (커밋 제외).
