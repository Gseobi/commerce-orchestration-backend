# 운영 인증 및 비밀정보 점검

#159 기준으로 설정과 필터 체인을 검토했습니다. 외부 IdP, PG와 운영 비밀 저장소에는 접속하지 않았습니다.

| 영역 | 확인 결과와 이번 조치 |
|---|---|
| 인증 | `SecurityConfig`의 기본 모드는 disabled이며 일반 요청은 거부됩니다. demo는 local·test·integration-test에서만 허용하며 prod·production과 섞이면 기동을 거부합니다. 운영 가맹점 API에는 OIDC 설정이 필요합니다. |
| OIDC | `OidcProperties`는 운영 HTTPS, 발급자와 JWKS 주소, 대상 및 시간 제한을 검사합니다. 실제 발급자와의 키 교체·폐기 리허설은 남아 있습니다. |
| DB | 공통 설정의 로컬 비밀번호가 운영에 적용될 수 있었습니다. `ProductionSecrets`는 prod 또는 production에서 비밀번호가 없거나 공백 또는 로컬 기본값이면 일반 DataSource·Flyway 빈 초기화 전에 중단합니다. |
| 로그 | JWT·OIDC·결제 설정 레코드의 기본 문자열 표현이 필드 값을 포함했습니다. 세 레코드의 `toString()`은 값 전체를 가립니다. 개별 접근자와 직렬화에는 적용되지 않습니다. |

배포 시 prod 또는 production 프로필을 명시하고 비밀 저장소에서 `DB_PASSWORD` 또는 `spring.datasource.password`를 주입합니다. JDBC URL에 자격 증명을 넣지 않습니다. 별도 DB 인증 방식을 사용할 때는 이 비밀번호 정책과의 호환성을 먼저 확인합니다. 이 검사는 저장소 출처나 비밀번호 강도를 보장하지 않습니다.

재현은 저장소 루트에서 `./gradlew test --tests '*ProductionSecretsTest' --tests '*SecurityModeTest' --tests '*OidcPropertiesTest'`로 진행합니다. 실제 배포 전에는 격리 환경에서 비밀번호 교체 후 새 연결의 성공과 구 자격 증명 폐기를 확인하고 로그와 진단 자료의 노출 여부를 점검합니다.
