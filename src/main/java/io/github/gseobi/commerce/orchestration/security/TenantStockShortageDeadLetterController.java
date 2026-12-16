package io.github.gseobi.commerce.orchestration.security;

import io.github.gseobi.commerce.orchestration.admin.api.TenantStockShortageDeadLetterApplication;
import io.github.gseobi.commerce.orchestration.admin.api.TenantStockShortageRecoveryApplication;
import io.github.gseobi.commerce.orchestration.common.api.ApiResponse;
import io.github.gseobi.commerce.orchestration.common.error.BusinessException;
import io.github.gseobi.commerce.orchestration.common.error.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MissingServletRequestParameterException;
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
class TenantStockShortageDeadLetterController {

    static final String PATH = "/api/merchants/{merchantId}/stock-shortage-dead-letters";
    static final String REQUEUE_PATH = PATH + "/{outboxId}/requeue";

    private final MerchantRequestAccessAdapter access;
    private final TenantStockShortageDeadLetterApplication deadLetters;
    private final TenantStockShortageRecoveryApplication recovery;

    @GetMapping(PATH)
    ApiResponse<?> list(@PathVariable long merchantId, @RequestParam(defaultValue = "0") long afterOutboxId) {
        if (afterOutboxId < 0) {
            throw new BusinessException(ErrorCode.BAD_REQUEST);
        }
        return ApiResponse.success(deadLetters.list(merchantId, access.trustedActorId(), afterOutboxId));
    }

    @PostMapping(REQUEUE_PATH)
    ResponseEntity<Void> requeue(@PathVariable long merchantId, @PathVariable long outboxId,
            @RequestParam long expectedVersion) {
        if (outboxId <= 0 || expectedVersion < 0) {
            throw new BusinessException(ErrorCode.BAD_REQUEST);
        }
        if (!recovery.requeue(merchantId, access.trustedActorId(), outboxId, expectedVersion)) {
            throw new BusinessException(ErrorCode.TENANT_STOCK_SHORTAGE_REQUEUE_CONFLICT);
        }
        return ResponseEntity.noContent().build();
    }

    @ExceptionHandler({MethodArgumentTypeMismatchException.class, MissingServletRequestParameterException.class})
    ResponseEntity<ApiResponse<Void>> invalidParameter() {
        return ResponseEntity.badRequest().body(
                ApiResponse.error(ErrorCode.BAD_REQUEST.getCode(), ErrorCode.BAD_REQUEST.getMessage()));
    }
}
