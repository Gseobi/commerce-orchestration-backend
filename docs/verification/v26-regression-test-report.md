# V26 회귀 검증 보고서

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
