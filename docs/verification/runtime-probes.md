# JVM과 작업 풀, PostgreSQL, Kafka 복구 측정

공용 CI 변경과 전체 회귀에서는 네 가지 실험을 실행합니다. 일반 모듈 변경에는 전용 컨테이너 두 개를 추가로 기동하지 않습니다. 측정 코드는 테스트 소스에만 있습니다.

## 재현 방법

Java 21 보안 기준을 충족하는 JDK와 Linux Docker 데몬이 필요합니다. Kafka 전용 컨테이너에 pause 및 unpause를 실행할 수 있어야 합니다. 저장소 루트에서 실행합니다.

```bash
python3 -B -m unittest discover -s scripts -p 'test_*.py'
python3 scripts/ci_scope.py plan --full
python3 scripts/ci_scope.py test
python3 scripts/ci_scope.py integrationTest
```

각 작업의 콘솔과 Actions 요약에서 PROBE 표를 확인합니다. Gradle만 실행하면 build/test-results 아래 각 클래스의 XML에서 system-out을 확인합니다. 동일 커밋과 CPU·메모리 제한으로 반복하고 JVM 옵션과 Docker 버전을 함께 기록합니다.

| 표 | 실험과 판정 | 수치 해석 |
|---|---|---|
| PROBE_JVM | JvmPressureTest에서 정산 이벤트 JSON 왕복 2천 건으로 예열하고 500건씩 100회 처리해 주문 번호 합을 검증합니다. | 힙 사용량 시작값·관측 최댓값과 종료 시 프로세스 RSS는 KiB입니다. RSS 미지원 시 0이며 GC 횟수·누적 시간(ms)은 지원하는 MXBean의 증분입니다. GC 시간은 개별 일시정지 시간이 아닙니다. p95·p99는 500건 단위 μs입니다. |
| PROBE_SCHED | SchedulerPressureTest에서 정산 작업자를 100ms 이상 점유하고 같은 풀의 후속 작업이 대기하는 동안 재고 풀의 독립 실행과 정산 재개를 검증합니다. | 제출부터 시작까지 μs입니다. busy_us / window_us는 실험 구간 정산 작업자의 점유 비율입니다. I/O 대기가 포함되며 CPU 사용률과 구분합니다. |
| PROBE_DB | PoolPressureIntegrationTest에서 연결 2개를 선점해 대기자 4명을 확인한 뒤 반환합니다. 매번 SELECT 1을 확인하고 종료 시 사용·대기 0건을 요구합니다. | 구간당 20회 연결 획득 p95(μs)입니다. 쿼리 시간은 제외하고 포화 구간에는 의도한 대기와 관측 시간이 포함됩니다. |
| PROBE_KAFKA | BrokerRecoveryIntegrationTest에서 전용 단일 파티션에 예열·정상·일시 정지·재개 각 100건을 전송합니다. 정지 중 응답 대기, 전체 순서·값·오프셋과 마지막 위치 400을 확인합니다. | 정상·재개 처리량은 100 × 1,000,000 / 배치 μs입니다. recovery_us는 정지 해제 요청부터 대기 배치 소비 완료까지입니다. 브로커 재시작과 복제 장애는 다루지 않습니다. |

네 실험은 독립 실행입니다. 테스트 JVM과 전용 컨테이너에서 얻은 단일 실행 수치를 운영 SLO 또는 풀 크기로 사용하지 않습니다. 다음 검증은 같은 요청 부하에서 DB 대기, Kafka 지연, 애플리케이션 지연과 메모리 변화를 동시에 수집하는 것입니다.
