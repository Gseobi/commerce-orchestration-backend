# 재고 부족 메시지 격리 저장 장애 검증

[TenantStockDeliveryIntegrationTest](../../src/test/java/io/github/gseobi/commerce/orchestration/infrastructure/kafka/TenantStockDeliveryIntegrationTest.java)의
`quarantineWriteFailureKeepsPartitionPendingUntilRecovery`는 격리 기록을 저장할 수 없는 동안 소비자가 잘못된 메시지를 건너뛰는지 검사합니다.

Docker가 실행 중인 환경에서 저장소 루트에서 실행합니다.

```bash
./gradlew integrationTest --tests '*TenantStockDeliveryIntegrationTest' --rerun-tasks
```

1. PostgreSQL 테스트 트리거로 재고 부족 토픽 0번 파티션의 첫 격리 기록 INSERT를 실패시킵니다. 두 번째 쓰기는 별도 트랜잭션의 advisory lock으로 대기시킵니다. 롤백해도 증가하는 시퀀스로 재시도를 관측합니다.
2. 잘못된 JSON 뒤에 주문 예약으로 생성한 정상 이벤트와 동일 payload의 재전송을 넣습니다. 격리 기록이 없는 동안 소비 그룹의 다음 오프셋이 실패 오프셋을 넘지 않고 알림 수신함이 비어 있어야 합니다.
3. 잠금을 해제하고 30초 이내에 소비 그룹 커밋이 재전송까지 진행하는지 확인합니다. 해당 구간의 실패 기록은 원래 오류 오프셋 한 건, 수신함은 해당 재고 이동 한 건이어야 합니다. 잠금 해제부터 커밋 관측까지의 경과 시간은 Gradle 테스트 XML의 system-out에 남습니다.

검증 대상은 테스트 컨테이너에서의 격리 쓰기 실패와 복구입니다. DB 전체 중단, 브로커 장애, 다중 소비 그룹과 운영 부하에서의 지연은 별도 검증합니다. 30초는 테스트 대기 한도이며 운영 SLO는 미확정입니다.
