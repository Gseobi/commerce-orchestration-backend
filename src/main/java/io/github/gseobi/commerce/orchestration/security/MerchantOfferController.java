package io.github.gseobi.commerce.orchestration.security;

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
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestController
@ConditionalOnProperty(name = "app.security.mode", havingValue = "oidc")
@lombok.RequiredArgsConstructor
class MerchantOfferController {
    static final String PATH = "/api/merchants/{merchantId}/catalog/skus/{skuId}/offer";
    private final MerchantRequestAccessAdapter access;
    private final TenantCatalogApplication catalog;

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

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ResponseEntity<ApiResponse<Void>> invalidPath() {
        return ResponseEntity.badRequest().cacheControl(CacheControl.noStore())
                .body(ApiResponse.error(ErrorCode.BAD_REQUEST.getCode(), ErrorCode.BAD_REQUEST.getMessage()));
    }
}
