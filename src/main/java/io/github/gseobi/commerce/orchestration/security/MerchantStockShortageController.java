package io.github.gseobi.commerce.orchestration.security;

import io.github.gseobi.commerce.orchestration.common.api.ApiResponse;
import io.github.gseobi.commerce.orchestration.common.error.BusinessException;
import io.github.gseobi.commerce.orchestration.common.error.ErrorCode;
import io.github.gseobi.commerce.orchestration.inventory.api.TenantStockShortages;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantPermission;
import io.github.gseobi.commerce.orchestration.inventory.api.TenantStockBalances;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestController
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.security.mode", havingValue = "oidc")
class MerchantStockShortageController {
    static final String PATH = "/api/merchants/{merchantId}/stores/{storeId}/skus/{skuId}/shortages";

    private final MerchantRequestAccessAdapter access;
    private final TenantStockShortages shortages;
    private final TenantStockBalances balances;

    static final String AVAILABILITY = "/api/merchants/{merchantId}/stores/{storeId}/skus/{skuId}/availability";

    @GetMapping(AVAILABILITY)
    ApiResponse<TenantStockBalances.Availability> availability(
            @PathVariable long merchantId, @PathVariable long storeId, @PathVariable long skuId) {
        var scope = access.authorize(merchantId, MerchantPermission.READ);
        if (storeId <= 0 || skuId <= 0) {
            throw new BusinessException(ErrorCode.BAD_REQUEST);
        }
        return ApiResponse.success(balances.availability(scope.merchantId(), storeId, skuId)
                .orElseThrow(() -> new BusinessException(ErrorCode.STOCK_BALANCE_NOT_FOUND)));
    }

    @GetMapping(PATH)
    ApiResponse<List<TenantStockShortages.Shortage>> history(
            @PathVariable long merchantId, @PathVariable long storeId, @PathVariable long skuId,
            @RequestParam(defaultValue = "0") long afterMovementId,
            @RequestParam(defaultValue = "50") int limit) {
        var context = access.authorize(merchantId, MerchantPermission.READ);
        if (storeId <= 0 || skuId <= 0 || afterMovementId < 0 || limit < 1 || limit > 100) {
            throw new BusinessException(ErrorCode.BAD_REQUEST);
        }
        return ApiResponse.success(shortages.history(context.merchantId(), storeId, skuId, afterMovementId, limit));
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ResponseEntity<ApiResponse<Void>> invalidPathIdentifier() {
        return ResponseEntity.badRequest().body(
                ApiResponse.error(ErrorCode.BAD_REQUEST.getCode(), ErrorCode.BAD_REQUEST.getMessage()));
    }
}
