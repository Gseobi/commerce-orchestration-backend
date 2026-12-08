# 가맹점 초대 전달과 OIDC 수락 계약

OIDC 수락 HTTP는 [내부 초대 구현](merchant-membership-invitations.md)의 수락·감사
로직을 재사용합니다. 발급은 내부 계약으로 제공하며, 실제 전달 채널과 운영 활성화는 후속 범위입니다.

## 발급과 전달

1. 운영 승인을 받은 provisioning 워크플로가 가맹점과 대상 역할을 결정합니다. 참여자의
   검증된 OIDC issuer와 subject를 기존 규칙으로 정규화해 발급자와 대상 actor를 확정합니다.
   이메일 주소와 자유 입력 actor ID는 권한이나 계정 연결 근거로 사용하지 않습니다.
2. 워크플로는 가맹점 범위의 별도 provisioning 승인과 발급자의 현재 OPERATOR 권한을
   확인한 뒤 `MerchantMembershipInvitations.issue`를 호출합니다. 업무 `WRITE`나 JWT의
   role/group만으로는 워크플로의 발급 권한을 부여하지 않습니다. 초기에는 발급용 public
   API를 열지 않습니다.
3. 초대 원문은 첫 발급 호출에서 받은 값을 확인된 수신자에게 승인된 비공개 전달 경로로 한 번
   건넵니다. 초기 전달 방식은 운영 승인 단계에서 정합니다. 초대 화면으로 이동하는 일반
   링크에 토큰을 포함하지 않고, 수신자가 로그인 후 입력란에 직접 입력하도록 안내합니다.
   지원 티켓, 메일 본문, URL 경로·query·fragment, 이벤트, 장기 보관되는 큐에는 원문을
   넣지 않습니다. 전달 로그는 처리 상태만 기록합니다.
4. 전달 중단이나 응답 유실에는 이전 원문을 조회하거나 재전송하지 않습니다. 현재 내부
   계약에서는 미수락 초대의 취소·만료 또는 발급자 권한 회수 이후 새 발급이 가능합니다.
   초대 ID를 보유한 승인된 내부 운영자는 [내부 단건 취소](merchant-membership-invitations.md)를
   호출할 수 있습니다. 발급 응답과 내부 ID를 모두 잃은 경우의 조회·복구는 후속 범위입니다.

## 수락 HTTP

| 구분 | 계약 |
|---|---|
| 경로 | `POST /api/merchants/{merchantId}/membership-invitations/accept` |
| 인증 | OIDC mode 전용. 기존 Resource Server가 검증한 access token과 `MerchantRequestAccessAdapter.trustedActorId()`로 수신자 actor를 확정합니다. |
| 요청 | 양수 `merchantId` 경로 변수와 JSON body의 문자열 `token`만 사용합니다. actor, role, issuer, merchant 정보가 body나 별도 헤더에 들어와도 권한 근거로 사용하지 않습니다. 쿼리 문자열과 계약 외 body 필드는 거부합니다. JSON 요청 본문의 최대 크기는 1024바이트입니다. |
| 인가 | 기존 merchant membership `READ`·`WRITE`를 사전 요구하지 않습니다. 검증된 로그인 actor와 초대가 같은 가맹점과 대상 actor에 묶여 있는지 내부 수락 서비스가 판정합니다. |
| 연결 | 요청 어댑터는 `MerchantMembershipInvitations.accept`를 한 번 호출합니다. 내부의 잠금·만료·미사용·발급자 재확인과 감사 트랜잭션을 유지합니다. |

응답에는 토큰, digest, OIDC claims, 초대 역할, 실패 원인별 상태를 반환하지 않습니다.
성공과 오류 모두 `Cache-Control: no-store`를 적용합니다.

| 조건 | 응답 |
|---|---|
| membership 신규 생성 완료 | `204 No Content`, 빈 응답 |
| OIDC access token 누락·검증 실패 | `401 UNAUTHORIZED`, 기존 오류 envelope |
| 잘못된 JSON·필수 필드 누락·추가 필드·자료형 오류·유효하지 않은 merchant ID | `400 BAD_REQUEST`, 기존 오류 envelope |
| 잘못된 초대 토큰, 만료·소비, 다른 가맹점·actor, 정지 가맹점, 발급자 권한 회수, 기존 membership | 동일한 `403 FORBIDDEN`, 기존 오류 envelope와 동일한 고정 메시지 |
| 감사 또는 DB 쓰기 실패 | `500 INTERNAL_SERVER_ERROR`, 일반 오류 메시지, 상태 변경 롤백 |

응답 유실 후 같은 토큰으로 재호출해도 권한과 감사는 한 번만 기록됩니다. 최초 호출이 이미
커밋됐다면 재호출은 일반 `403`으로 종료됩니다. 고객 지원과 UI는 사용한 토큰의 상태를
조회하는 대신 해당 계정의 가맹점 접근 여부를 기존 인가 흐름으로 확인합니다.

## 원문 노출 방지

- 브라우저는 수락 토큰을 요청 body에만 넣습니다. 저장소, 자동 저장 폼, 분석 이벤트,
  오류 리포트, 클라이언트 추적 데이터에 복제하지 않습니다.
- 이 경로의 요청 body와 `Authorization`은 애플리케이션·reverse proxy·APM·오류 수집에서
  수집하지 않습니다. JSON 파싱·검증 예외의 입력값과 stack trace를 그대로 기록하지 않습니다.
  응답 예시, 요청 로그, 감사와 metric tag에 원문·digest를 남기지 않습니다.
- 업무 WRITE 허용, 임의 메서드 공개 또는 merchant 경로 전체 허용을 함께 변경하지 않습니다.
  OIDC chain에 위 `POST` 한 개를 추가하고 demo/disabled에서 요청이 초대 서비스에 도달하지
  않도록 확인합니다.

## 검증 시나리오와 출시 확인

| 순서 | 확인할 결과 |
|---|---|
| 1. 수락 어댑터와 Security filter | 정상 수락, 잘못된 issuer/audience와 ID token의 401, actor·role 변조 및 cross-tenant 차단, 잘못된 body·ID의 400, 다른 method와 demo/disabled 차단. |
| 2. 내부 계약 회귀 | 동시 요청 한 건만 204 및 성공 감사 한 건, 만료 직전·이후 판정, 재호출, 가맹점 정지와 발급자 회수, 감사 장애 롤백 후 유효한 재시도. Testcontainers로 실행합니다. |
| 3. 전달·운영 검증 | 승인된 전달 경로와 수신자 계정 검증을 결정합니다. 시험 토큰 표식을 사용해 브라우저, 프록시, 애플리케이션 로그·APM에서 노출이 없는지, rate limit과 전달 실패 지원 정책을 확인합니다. |
| 4. 활성화 | 구현된 `POST`를 [OpenAPI](../openapi/openapi.yaml)에 반영했습니다. 실제 전달과 운영 테스트를 통과한 뒤 노출을 승인합니다. |

실제 IdP 연동, 초대 취소 HTTP, self-service 발급은 이 계약의 승인 범위 밖입니다.
