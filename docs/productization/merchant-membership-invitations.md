# 내부 Membership 초대와 수락

[가맹점 초기 등록·회수](merchant-membership-lifecycle.md)에 이어, 내부
`MerchantMembershipInvitations`가 활성 가맹점의 `VIEWER` 또는 `OPERATOR` 초대를 처리합니다.
발급은 운영 승인을 받은 내부 호출에서 같은 가맹점의 활성 OPERATOR만 할 수 있습니다.
가맹점과 대상 actor의 검증된 내부 식별자를 전달합니다. [OIDC 수락 HTTP](tenant-invitation-http-contract.md)에서 내부 수락 계약을
사용합니다. 공개 발급 HTTP, 토큰 전달 수단과 실제 IdP 연결은 후속 범위입니다.

- 발급 시 서버가 난수 32바이트를 생성하고 URL-safe Base64 토큰으로 한 번 반환합니다.
  V20 테이블에는 SHA-256 digest와 초대 범위, 역할, 발급자, 24시간 만료 시각만 저장합니다.
  아직 유효한 발급자가 낸 미수락 초대가 남아 있으면 새 토큰을 발급하지 않습니다.
- 수락 시 현재 가맹점과 검증된 actor, token digest, 미사용 상태 및 DB 만료 시각을
  대조합니다. 원 발급자가 해당 가맹점의 활성 OPERATOR여야 합니다. 다른 가맹점이나
  actor, 만료·소비된 초대, 정지 가맹점, 발급자 회수는 수락되지 않습니다.
- 가맹점 행을 잠그는 기존 등록·회수 트랜잭션에서 초대 소비, membership 생성,
  `INVITATION_ACCEPTED` 감사를 함께 커밋합니다. 감사 실패 시 세 변경이 롤백됩니다.
  여기서 감사의 요청자는 원 발급자이고 감사의 대상 actor는 초대를 수락한 사용자입니다.
- 동시 수락 또는 재호출은 한 건만 상태를 바꿉니다. 이미 있는 활성·회수 membership에
  초대 역할을 덮어쓰거나 회수를 복원하지 않습니다. 내부 발급은 기존 초대의 원문을
  재조회하지 않으며, 취소·만료 또는 발급자 회수 후 새 초대를 발급할 수 있습니다.
- 발급 결과에 내부 `invitationId`를 반환합니다. 승인된 운영 워크플로의 같은 가맹점
  활성 OPERATOR가 이 ID로 `MerchantMembershipInvitations.cancel`을 호출하면 미만료·
  미수락 초대를 취소합니다. 취소에 토큰 원문을 사용하지 않습니다.
- V21의 `cancelled_at`과 `cancelled_by`는 초대 행에 함께 남는 감사 근거입니다.
  취소와 수락은 같은 가맹점 잠금을 사용하며 하나만 성공합니다. 취소된 ID의 재요청은
  이후 발급된 초대에 영향을 주지 않습니다. 공개 HTTP 취소는 제공하지 않습니다.

토큰 원문을 HTTP URL, 로그, 감사, event payload에 기록하면 안 됩니다.
발급 결과의 문자열 표현에도 토큰을 포함하지 않습니다.

## 검증

```bash
./gradlew integrationTest --tests '*MerchantMembershipInvitationIntegrationTest'
```

PostgreSQL 테스트는 digest 저장과 actor·가맹점 격리, 만료 후 재발급, 동시 수락과 재호출,
VIEWER·회수된 발급자·정지 가맹점 차단, 기존 membership 보호, 감사 실패 롤백을 확인합니다.
취소 검증은 가맹점·OPERATOR 범위, 감사 필드, 만료·수락된 ID 차단, 수락 경합, 취소 후 재발급을 포함합니다.
