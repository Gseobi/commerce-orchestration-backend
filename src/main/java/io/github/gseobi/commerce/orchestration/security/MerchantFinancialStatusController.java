package io.github.gseobi.commerce.orchestration.security;

import io.github.gseobi.commerce.orchestration.common.api.ApiResponse;
import io.github.gseobi.commerce.orchestration.common.error.BusinessException;
import io.github.gseobi.commerce.orchestration.common.error.ErrorCode;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantPermission;
import io.github.gseobi.commerce.orchestration.orchestration.financial.TenantFinancialStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestController
@ConditionalOnProperty(name = "app.security.mode", havingValue = "oidc")
@RequiredArgsConstructor
class MerchantFinancialStatusController {
    static final String PATH = MerchantOrderController.PATH + "/financial-status";

    private final MerchantRequestAccessAdapter access;
    private final TenantFinancialStatus financial;

    @GetMapping(PATH)
    ApiResponse<TenantFinancialStatus.Snapshot> get(@PathVariable long merchantId, @PathVariable long orderId) {
        var context = access.authorize(merchantId, MerchantPermission.READ);
        if (orderId <= 0) throw new BusinessException(ErrorCode.BAD_REQUEST);
        return ApiResponse.success(financial.get(context.merchantId(), orderId));
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ResponseEntity<ApiResponse<Void>> invalid() {
        return ResponseEntity.badRequest().body(ApiResponse.error(ErrorCode.BAD_REQUEST.getCode(),
                ErrorCode.BAD_REQUEST.getMessage()));
    }
}
