package io.github.gseobi.commerce.orchestration.security;

import io.github.gseobi.commerce.orchestration.merchant.api.MerchantPermission;
import io.github.gseobi.commerce.orchestration.common.api.ApiResponse;
import io.github.gseobi.commerce.orchestration.common.error.BusinessException;
import io.github.gseobi.commerce.orchestration.common.error.ErrorCode;
import io.github.gseobi.commerce.orchestration.notification.api.StockWebhookReviews;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestController
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.security.mode", havingValue = "oidc")
class StockWebhookReviewController {

    static final String PATH = "/api/merchants/{merchantId}/stock-webhooks/manual-review";

    private final MerchantRequestAccessAdapter access;
    private final StockWebhookReviews reviews;

    @GetMapping(PATH)
    ApiResponse<List<StockWebhookReviews.Entry>> list(@PathVariable long merchantId, @RequestParam(defaultValue = "0") long afterMovementId) {
        if (afterMovementId < 0) {
            throw new BusinessException(ErrorCode.BAD_REQUEST);
        }
        var scope = access.authorize(merchantId, MerchantPermission.READ);
        return ApiResponse.success(reviews.findAfter(scope.merchantId(), afterMovementId));
    }

    static final String ACK_PATH = PATH + "/{movementId}/acknowledge";

    @PostMapping(ACK_PATH)
    ResponseEntity<Void> acknowledge(@PathVariable long merchantId, @PathVariable long movementId) {
        var scope = access.authorize(merchantId, MerchantPermission.WRITE);
        if (movementId <= 0) {
            throw new BusinessException(ErrorCode.BAD_REQUEST);
        }
        if (!reviews.acknowledge(scope.merchantId(), movementId, scope.actorId())) {
            throw new BusinessException(ErrorCode.WEBHOOK_REVIEW_CONFLICT);
        }
        return ResponseEntity.noContent().build();
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ResponseEntity<ApiResponse<Void>> invalidParameter() {
        return ResponseEntity.badRequest().body(
                ApiResponse.error(ErrorCode.BAD_REQUEST.getCode(), ErrorCode.BAD_REQUEST.getMessage()));
    }
}
