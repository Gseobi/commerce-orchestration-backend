# 가맹점 결제 서버 연동

계약 정보가 없어 두 어댑터 모두 비활성 상태이며 연동 테스트를 수행하지 않았습니다. 기존 mock 흐름은 유지합니다. 결제창, 공개 리다이렉트·웹훅 처리, 취소·환불은 포함하지 않습니다.

## 내부 호출 순서

1. 권한을 확인한 내부 호출자가 결제 준비 후 `TenantPaymentApprovalRequests.bindForApproval`로 V22 요청을 고정합니다. 활성 가맹점과 V16 자격 참조가 필요합니다. 금액은 주문·결제에 기록된 양의 정수 KRW만 허용합니다.
2. 서버가 발급한 요청 UUID 문자열을 [토스페이먼츠](https://docs.tosspayments.com/reference)의 `orderId` 또는 [포트원 V2](https://developers.portone.io/opi/ko/integration/start/v2/checkout)의 `paymentId`로 전달합니다. 내부 숫자 ID와 구분합니다.
3. 토스 인증 후 트랜잭션 밖에서 `TenantTossConfirmation.submit`에 가맹점·주문·결제 ID, 요청 UUID와 paymentKey를 전달합니다. REJECTED면 중단합니다. V42에서 요청을 선점한 호출만 서버 금액으로 승인 요청을 전송합니다. 전송 직전 장애도 선점을 유지하므로 결과가 없으면 수동 대조가 필요합니다.
4. 토스 LOOKUP_REQUIRED 또는 포트원 결제창 처리 후 `TenantPaymentApproval.resolve`로 조회합니다. 포트원에서 APPROVE는 요청 바인딩에만 사용하며 서버가 승인을 재전송하지 않습니다.

토스는 DONE, MID, 주문번호, 총액과 잔액을 대조합니다. 포트원은 PAID, 상점, LIVE 채널과 키, 결제 ID, 총액과 취소액 0을 확인합니다. 조회 실패·불일치·미발견은 미확정으로 유지합니다. 기존 전역 거래 ID 제약으로 100자를 넘는 토스 paymentKey는 전송 전에 거절하고 포트원 transactionId는 승인 근거로 채택하지 않습니다.

## 운영 설정 경계

`app.payment.contracts.enabled`가 true이고 test, integration-test, local 프로필이 모두 없을 때만 등록합니다. PRODUCTION만 지원합니다. 활성화 전에 운영 계정의 소유권과 거래 ID 유일성 범위를 별도로 확인해야 합니다.

서버 환경 변수 이름은 `COMMERCE_PG_{가맹점숫자ID}_{제공자}_{참조UUID}_{항목}`입니다. 참조 UUID는 V16 reference에서 하이픈을 제거하고 대문자로 변환합니다.

| 제공자 코드 | 환경 변수의 제공자 부분 | 필요한 항목 |
|---|---|---|
| toss-payments | TOSS_PAYMENTS | MID, SECRET (운영 시크릿 키) |
| portone-v2 | PORTONE_V2 | STORE_ID, CHANNEL_KEY, SECRET (V2 API Secret) |

비밀값은 서버에서만 주입합니다. 저장소, 요청 로그, PR에 기록하지 않습니다. [제공자 계약](tenant-payment-provider-contract.md)의 운영 검증이 남아 있습니다.
