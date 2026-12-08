package io.github.gseobi.commerce.orchestration.security;

import io.github.gseobi.commerce.orchestration.admin.api.TenantNotificationManualReviewApplication;
import io.github.gseobi.commerce.orchestration.common.api.ApiResponse;
import io.github.gseobi.commerce.orchestration.common.error.BusinessException;
import io.github.gseobi.commerce.orchestration.common.error.ErrorCode;
import io.github.gseobi.commerce.orchestration.notification.api.TenantNotificationManualReviewQuery.Page;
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
class TenantNotificationManualReviewController {

    static final String PATH = "/api/merchants/{merchantId}/settlement-notifications/manual-review";

    private final MerchantRequestAccessAdapter access;
    private final TenantNotificationManualReviewApplication manualReview;

    @GetMapping(PATH)
    ApiResponse<Page> list(@PathVariable long merchantId, @RequestParam(defaultValue = "0") long afterNotificationId) {
        if (afterNotificationId < 0) {
            throw new BusinessException(ErrorCode.BAD_REQUEST);
        }
        return ApiResponse.success(manualReview.list(merchantId, access.trustedActorId(), afterNotificationId));
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ResponseEntity<ApiResponse<Void>> invalidParameter() {
        return ResponseEntity.badRequest().body(
                ApiResponse.error(ErrorCode.BAD_REQUEST.getCode(), ErrorCode.BAD_REQUEST.getMessage()));
    }
}
