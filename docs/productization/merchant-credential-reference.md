# 가맹점 Provider Credential Reference 기반

이 단위는 [온보딩·credential 설계](tenant-onboarding-credential-design.md)의
내부 metadata 및 활성 조회 계약을 구현합니다. Flyway V16이 가맹점, provider code,
환경별 참조를 저장합니다. 가맹점별 provider 연결은 환경당 하나로 시작합니다.

## 현재 구현

- `ProviderCredentialReferences.registerPending`은 활성 가맹점의 범위에
  서버에서 생성한 UUID를 등록합니다. 같은 범위의 동시 요청이나 응답을 잃고 재시도한
  요청은 아직 PENDING일 때 동일한 참조를 반환합니다.
- 신뢰된 내부 워크플로가 외부 계정 연결을 확인한 뒤 범위와 UUID를 전달하여 활성화할 수
  있습니다. 동일 범위에서만 `PENDING → ACTIVE`를 적용합니다.
- `findActive`는 가맹점·provider·환경이 모두 일치하며 가맹점과 참조가 모두 ACTIVE일
  때만 UUID를 반환합니다. 호출자는 별도로 검증한 가맹점 범위를 전달해야 합니다.
- `disable`은 해당 범위와 UUID의 PENDING 또는 ACTIVE 참조를 DISABLED로 전환합니다.
  가맹점이 정지된 상태에서도 참조를 폐기할 수 있습니다. 폐기는 이후 조회부터 적용됩니다.
- UUID는 내부에서만 사용하는 불투명 참조입니다. credential 값이나 저장소 경로를 받거나
  저장하는 코드, 외부 호출, HTTP API는 제공하지 않습니다.

## 다음 구현 단위

Provider 계정 연결 검증, 실제 비밀 저장소와 환경별 권한, 참조 교체와 버전 운영, 감사,
서비스 호출 시점의 상태 재확인, 운영자 진입점은 후속 범위입니다. DISABLED 참조의 재활성화
및 교체는 현재 계약에 포함하지 않습니다. 이 조회 계약만으로 실행 중인 외부 호출을
중단하거나 제공자 측 값을 폐기하지는 않습니다.

## 검증 명령

```bash
./gradlew test --tests '*ProviderCredentialScopeTest'
./gradlew integrationTest --tests '*ProviderCredentialReferenceIntegrationTest'
```

통합 테스트는 실제 PostgreSQL에서 범위 격리, 동시 등록의 참조 일치, 정지·미등록
가맹점 차단, 비활성화 및 재활성화 방지를 확인하도록 작성했습니다. 이 단위는 기존
Testcontainers 설정을 재사용하므로 Docker에서 PostgreSQL·Kafka를 시작합니다.
