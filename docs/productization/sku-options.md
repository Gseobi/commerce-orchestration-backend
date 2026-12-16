# SKU 옵션 조합

권한을 확인한 내부 호출자가 TenantCatalogApplication.registerSku 마지막 인자로
`Map.of("색상", "파랑", "size", "M")`을 전달합니다. skuOptions로 같은 가맹점에서 조회합니다.
옵션은 최대 8개이며 이름과 값은 앞뒤 공백 제거 및 NFC 정규화 후 각각 32자(Java UTF-16 기준)까지 허용합니다.
대소문자를 구분합니다. 한 상품에서 같은 비어 있지 않은 조합은 순서에 관계없이 한 번만 등록됩니다.
기존 SKU에는 빈 조합을 적용합니다. 옵션을 바꿀 때는 새 SKU를 등록하고 기존 SKU 판매를 중지합니다.
주문 라인은 기존 SKU ID와 가격 스냅샷을 유지합니다. 별도 옵션 사전과 공개 등록 API는 제공하지 않습니다.

Docker 검증은 `./gradlew integrationTest --tests '*TenantCatalogSkuIntegrationTest' --tests '*TenantOrderCommandIntegrationTest'`로 실행합니다.
