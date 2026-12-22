package io.github.gseobi.commerce.orchestration.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.PutMapping;
import io.github.gseobi.commerce.orchestration.catalog.api.TenantCatalogApplication;
import io.github.gseobi.commerce.orchestration.common.api.ApiResponse;
import io.github.gseobi.commerce.orchestration.common.error.BusinessException;
import io.github.gseobi.commerce.orchestration.common.error.ErrorCode;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantPermission;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestController
@ConditionalOnProperty(name = "app.security.mode", havingValue = "oidc")
@lombok.RequiredArgsConstructor
class MerchantOfferController {
    static final String PATH = "/api/merchants/{merchantId}/catalog/skus/{skuId}/offer";
    private final MerchantRequestAccessAdapter access;
    private final TenantCatalogApplication catalog;

    static final String COLLECTION = "/api/merchants/{merchantId}/catalog/skus";

    @GetMapping(COLLECTION)
    ResponseEntity<ApiResponse<TenantCatalogApplication.Page>> search(@PathVariable long merchantId,
            @RequestParam(defaultValue = "") String q, @RequestParam(defaultValue = "0") long after) {
        var context = access.authorize(merchantId, MerchantPermission.READ);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(ApiResponse.success(catalog.search(context.merchantId(), q, after)));
    }

    @GetMapping(PATH)
    ResponseEntity<ApiResponse<TenantCatalogApplication.Offer>> get(@PathVariable long merchantId,
            @PathVariable long skuId) {
        var context = access.authorize(merchantId, MerchantPermission.READ);
        if (skuId <= 0) {
            throw new BusinessException(ErrorCode.BAD_REQUEST);
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(ApiResponse.success(catalog.offer(context.merchantId(), skuId)));
    }

    private final ObjectMapper mapper;

    @PutMapping(PATH)
    ResponseEntity<Void> replace(@PathVariable long merchantId, @PathVariable long skuId,
            HttpServletRequest request) {
        var context = access.authorize(merchantId, MerchantPermission.WRITE);
        try {
            JsonNode input = MerchantJsonBody.read(request, mapper);
            if (skuId <= 0 || input.size() != 4
                    || !input.path("version").isIntegralNumber() || !input.path("version").canConvertToLong()
                    || input.path("version").longValue() < 0 || !input.path("sellable").isBoolean()
                    || !input.path("unitPrice").isNumber() || !input.path("currency").isTextual()) {
                throw new BusinessException(ErrorCode.BAD_REQUEST);
            }
            catalog.updateSkuOffer(context.merchantId(), skuId, input.get("unitPrice").decimalValue(),
                    input.get("currency").textValue(), input.get("sellable").booleanValue(),
                    input.get("version").longValue());
            return ResponseEntity.noContent().build();
        } catch (IllegalArgumentException ex) {
            throw new BusinessException(ErrorCode.BAD_REQUEST);
        }
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ResponseEntity<ApiResponse<Void>> invalidPath() {
        return ResponseEntity.badRequest().cacheControl(CacheControl.noStore())
                .body(ApiResponse.error(ErrorCode.BAD_REQUEST.getCode(), ErrorCode.BAD_REQUEST.getMessage()));
    }
}
