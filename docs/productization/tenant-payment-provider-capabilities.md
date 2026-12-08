# 가맹점 결제 provider 능력과 참조 조회

[가맹점 결제 제공자 설계](tenant-payment-provider-contract.md)의 첫 구현 단위입니다.
`TenantPaymentProviderBindings`는 내부에서 전달한 가맹점·provider·환경과 업무 동작이
등록된 능력에 맞는지 검사하고 [V16 활성 참조](merchant-credential-reference.md)를 조회합니다.

- `TenantPaymentProviderCapability` bean으로 provider와 환경, 지원 동작을 명시합니다.
  동작은 승인, 취소, 상태 확인, callback 검증입니다. 동일 provider·환경의 중복 선언은
  초기화에 실패합니다.
- 코드에서 기본 capability bean을 등록하지 않습니다. 기존 mock과 legacy 승인·취소
  adapter는 이 목록에 자동으로 들어가지 않습니다.
- 미등록 provider·환경은 `PROVIDER_NOT_REGISTERED`, 미지원 동작은
  `OPERATION_NOT_SUPPORTED`를 반환합니다. 두 경우에는 credential을 조회하지 않습니다.
- 지원 동작은 `ProviderCredentialReferences.findActive`에 원래 가맹점·provider·환경을
  전달합니다. 활성 참조가 없으면 `ACTIVE_BINDING_NOT_FOUND`입니다. 정지·폐기 등
  구체적인 사유를 추론해 다른 가맹점이나 환경을 조회하지 않습니다.
- 결과에 있는 UUID는 조회 시점의 불투명 참조입니다. 호출자가 신뢰된 가맹점 범위를
  확정해야 하며, 이 결과는 외부 계정 확인이나 실제 호출 승인을 대신하지 않습니다.

구현 범위는 능력 등록과 내부 참조 조회입니다. 실제 secret 조회, provider 호출,
승인 의도 저장·상태 전이, callback HTTP, DB 변경은 후속 작업입니다.

```bash
./gradlew test --tests '*TenantPaymentProviderBindingServiceTest'
```
