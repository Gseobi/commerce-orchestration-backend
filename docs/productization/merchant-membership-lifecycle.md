# 내부 가맹점 운영자 등록과 Membership 회수

[온보딩 설계](tenant-onboarding-credential-design.md)의 첫 구현 단위입니다.
`MerchantMembershipLifecycle`은 운영 승인을 받은 내부 워크플로에 초기 등록과 회수 기능을 제공합니다.
요청·대상 actor는 검증한 OIDC 신원에서 얻는 기존 canonical 형식(`oidc:`와 64자리 소문자 hex)을 사용합니다.
형식 확인은 OIDC 신원 검증이나 운영 승인 자체를 대신하지 않습니다.

| 작업 | 성공 조건 | 실패 처리 |
|---|---|---|
| 초기 OPERATOR 등록 | 활성 가맹점, 과거 OPERATOR membership 없음, 대상 actor의 기존 membership 없음 | 조건 불일치 시 `false`. 동일 요청은 기존 권한을 수정하거나 새 감사를 쓰지 않음. |
| Membership 회수 | 활성 가맹점, 같은 가맹점의 활성 OPERATOR가 요청, 대상 membership 활성, 회수 후 운영자가 한 명 이상 남음 | 가맹점 또는 요청자 권한이 유효하지 않으면 `FORBIDDEN`. 대상이 없거나 이미 회수됐거나 마지막 운영자면 `false`. |
| 입력 확인 | 양수 가맹점 ID, 요청자·대상 canonical actor ID | 형식이 유효하지 않으면 `FORBIDDEN`. |

두 작업 모두 이미 커밋된 가맹점을 대상으로 별도의 `READ COMMITTED` 트랜잭션에서 실행합니다.
가맹점 행을 `FOR UPDATE`로 잠근 뒤 membership을 읽습니다. 동일 가맹점의 동시 작업은 이전
변경이 커밋된 상태를 확인하므로 첫 운영자가 중복 등록되거나 마지막 운영자가 동시에 제거되지
않습니다. 향후 초대·역할 변경도 동일한 잠금 순서를 따라야 합니다.

Flyway V18의 `merchant_membership_audit`에는 성공 시점, 가맹점, 요청자와 대상의 내부
식별자, 대상 역할, 수행 작업을 저장합니다. membership 변경과 감사 삽입은 같은 트랜잭션에서
커밋됩니다. 감사 삽입이 실패하면 권한 변경도 롤백합니다. 회수 후 다음 `authorize` 호출부터
기존 권한 조회가 거부합니다.

현재는 공개 HTTP, 초대와 역할 변경, 회수 취소, 실제 IdP 연결을 추가하지 않습니다.
최초 운영 승인과 요청 actor를 검증된 신원에 연결하는 책임은 호출 워크플로에 있습니다.

## 검증

```bash
./gradlew integrationTest --tests '*MerchantMembershipLifecycleIntegrationTest'
```

PostgreSQL 통합 테스트는 동시 초기 등록과 겹치는 운영자 회수, 잘못된 actor·가맹점, 타
가맹점·VIEWER 차단, 감사 실패 롤백, 회수 이후 권한 거부를 확인합니다.
