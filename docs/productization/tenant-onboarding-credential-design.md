# 가맹점 온보딩과 Provider Credential 설계

상태: 1C 설계안. 기준은 PR #18이 병합된 `main`의 `7330d7f`입니다.
이 문서는 P0의 가맹점 계정 연결, membership 수명주기와 credential reference 저장 경계를 정의합니다.

현재 [OIDC Resource Server](oidc-resource-server.md)는 고정 issuer·audience·JWKS로 검증한
access token의 issuer/subject에서 canonical `actorId`를 만듭니다.
[Merchant Membership Access](merchant-membership-access.md)는 사업자 상태와 활성 membership을
조회해 `VIEWER`에 READ, `OPERATOR`에 READ·WRITE를 부여합니다. PR #18의 정산 복구
내부 진입점도 같은 권한 계약을 사용합니다. [기존 IdP 후보 비교](saas-hardening-plan.md#idp-candidates--제공자-계약-비교)는
provider 선정의 출발점이며, 실제 연동은 별도 승인과 검증을 거칩니다.

## 모듈과 데이터 소유권

| 영역 | 책임 |
|---|---|
| Security/OIDC | access token 검증, 기존 canonical actorId 생성, 신뢰된 주체를 application contract에 전달 |
| Merchant | merchant/membership/invitation 상태, 가맹점·actor 범위의 권한 판정, 가입·변경·회수 감사 |
| Provider 연동 | provider 계정과 가맹점의 연결 검증, credential metadata 및 버전 관리, 외부 호출 |
| Secret-store adapter | 허가된 연결에서 서버가 선택한 reference의 값 조회 및 외부 adapter 호출에만 제공 |

OIDC claims는 신원 판정에 사용합니다. provider의 role·email·group과 요청의 actorId를
근거로 membership을 만들지 않습니다. 가맹점의 업무 WRITE와 membership 관리 권한은
별도 계약으로 두며 초기 내부 단위에서도 WRITE만으로 권한을 부여하거나 회수할 수 없습니다.
다른 모듈은 공개 application contract를 사용하고 merchant repository를 직접 조회하지 않습니다.

## 계정 연결과 membership 수명주기

1. **초기 운영자 등록** — 현재 trusted bootstrap 경로를 출발점으로 사용합니다. 운영 담당자가
   가맹점 대표의 신원을 사전 확인하고 서버가 검증한 IdP actor와 연결한 뒤, 해당 가맹점의
   첫 `OPERATOR`를 명시적으로 등록합니다. 새 사용자의 첫 로그인만으로 권한을 부여하지 않습니다.
2. **초대 발급** — 초기에는 승인된 내부 provisioning 호출에서 대상 가맹점, 검증된 초대 대상
   actor, 부여할 역할, 만료 시각을 고정합니다. 초대 수락용 일회성 값은 원문 대신 digest를
   저장합니다. 외부 전달 방식은 후속 단위에서 정하며 URL·로그·감사에 원문을 남기지 않습니다.
3. **수락** — 로그인 주체가 초대 대상 actor와 일치하고 가맹점이 활성일 때만 처리합니다.
   활성·미만료 초대를 한 번 소비하는 변경과 `(merchant_id, actor_id)` membership 변경 및
   감사 기록을 같은 트랜잭션으로 처리합니다. 중복 요청은 역할을 다시 변경하거나 감사 기록을
   추가하지 않습니다. 이미 활성인 membership에는 초대로 역할을 덮어쓰지 않습니다.
4. **변경·회수** — 재초대에 의한 회수 복원과 역할 변경은 별도 승인 및 감사 대상으로 둡니다.
   활성 가맹점에서 마지막 `OPERATOR`를 제거할 수 없도록 동일 가맹점의 bootstrap·역할 변경·
   회수를 merchant 기준으로 직렬화합니다. 가맹점 운영 종료는 기존 정지 흐름으로 처리합니다.
5. **재인증·IdP 이전** — issuer 또는 subject가 바뀌면 별도 actor입니다. 계정 이전은 운영
   담당자가 기존·신규 주체를 각각 확인하고 권한 이전을 승인합니다. 동일 이메일을 근거로
   membership을 자동 승계하지 않습니다.

초대의 제안 상태는 `PENDING → ACCEPTED` 또는 `PENDING → CANCELLED`입니다.
만료된 초대는 상태가 아직 `PENDING`이어도 소비할 수 없습니다. 가맹점 정지와 동시 수락이
성공하지 않도록 상태 확인을 membership 변경과 같은 일관성 경계에 넣습니다. 권한 회수는
기존처럼 다음 `authorize` 호출부터 적용하며 이미 실행 중인 업무의 소급 취소는 별도 과제입니다.

감사에는 가맹점 ID, 요청/대상 actor의 내부 식별자, 역할 변경, 결과와 시각을 기록합니다.
토큰, 이메일, 초대 원문은 감사와 로그에서 제외하며 가맹점·actor를 metric tag로 사용하지 않습니다.

## Credential Reference 경계

| 구분 | 저장·사용 설계 |
|---|---|
| OIDC/JWKS | 기존 운영 설정의 신뢰 대상입니다. 가맹점이 변경하는 provider 계정 설정에서 issuer/JWKS를 받지 않습니다. |
| Provider 연결 metadata | 관계형 DB에 `merchantId`, provider 종류, 확인된 외부 계정 식별자, 환경, 상태, credential reference 및 활성 버전을 저장합니다. |
| Secret 값 | 별도 secret store에 둡니다. 관리 요청과 응답에는 값을 받거나 반환하지 않으며 애플리케이션 DB·Git·로그·event payload에 복제하지 않습니다. |
| Runtime 사용 | 서버가 업무의 merchant와 연결 ID로 유효한 연결을 조회합니다. 환경·활성 상태·용도가 맞을 때만 전용 adapter가 승인된 reference와 버전을 사용합니다. |

reference는 서버가 관리하는 불투명 식별자입니다. API로 받은 임의 경로나 리소스 식별자를
secret-store 조회에 넘기지 않습니다. sandbox와 production의 namespace 및 서비스 권한을 분리합니다.
작업 재시도 시 현재 적용 가능한 연결·버전을 다시 확인합니다. secret 조회 오류나 폐기된
reference에서는 외부 호출을 보류하며 다른 가맹점의 credential로 대체하지 않습니다.

버전 교체는 새 값을 secret store에 등록하고 연결 검증을 통과한 뒤 DB 활성 포인터를
조건부 변경합니다. 작업 중인 호출이 있으면 교체 전 버전의 제거 시점을 명시적으로 정합니다.
긴급 폐기는 기존 버전 사용을 중단하는 별도 운영 절차로 둡니다. 외부 결제 결과가 불명확한
경우의 재호출 여부는 결제 provider의 멱등 계약과 확인 절차를 따릅니다.

## 구현 순서와 완료 근거

| 단위 | 이전 단위 | 완료 근거 |
|---|---|---|
| 1. 내부 초기 등록·회수 | 기존 OIDC actor와 merchant 권한 계약 | 신뢰된 운영 경로에서만 첫 권한 부여. 타 가맹점, VIEWER, 정지 상태, 마지막 운영자 동시 회수 검증. |
| 2. 초대·수락 | 내부 등록·감사 | actor 불일치·만료·취소·정지 거부, 동시 수락 한 건, 감사 실패 시 상태 변경 롤백 검증. |
| 3. Credential metadata·조회 port | 연결 소유권·환경 계약 | 타 가맹점 참조 차단, 비활성·오류 시 호출 보류, 동시 버전 교체 한 건, 값 비노출 검증. 1~2와 독립 설계 가능. |
| 4. 실환경 검증 | 실제 IdP 및 secret store 선정·승인 | 제공자와 sandbox에서 issuer/audience/rotation, membership 회수·격리, 최소 권한·버전 교체를 재현. |

실제 IdP 및 secret-store 선택, 운영자 최초 신원 확인 절차, 초대 전달 방식, 감사 보존 정책이
남아 있습니다. 실제 계정 생성·SDK 추가·환경 변경은 이번 설계 범위 밖입니다.
