package io.github.gseobi.commerce.orchestration.security;

import io.github.gseobi.commerce.orchestration.common.api.ApiResponse;
import io.github.gseobi.commerce.orchestration.common.error.BusinessException;
import io.github.gseobi.commerce.orchestration.common.error.ErrorCode;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantPermission;
import io.github.gseobi.commerce.orchestration.order.api.CreateTenantOrderCommand;
import io.github.gseobi.commerce.orchestration.order.api.TenantOrderCommands;
import io.github.gseobi.commerce.orchestration.order.api.TenantOrderQuery;
import io.github.gseobi.commerce.orchestration.order.api.TenantOrderView;
import java.util.UUID;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestController
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.security.mode", havingValue = "oidc")
class MerchantOrderController {

    static final String COLLECTION_PATH = "/api/merchants/{merchantId}/orders";
    static final String PATH = COLLECTION_PATH + "/{orderId}";
    static final String CANCEL_PATH = PATH + "/cancel";
    private static final Pattern UUID_HEADER =
            Pattern.compile("[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}", Pattern.CASE_INSENSITIVE);

    private final MerchantRequestAccessAdapter access;
    private final TenantOrderQuery orders;
    private final TenantOrderCommands commands;

    @GetMapping(COLLECTION_PATH)
    ApiResponse<TenantOrderQuery.Page> listOrders(@PathVariable Long merchantId,
            @RequestParam(defaultValue = "0") long before) {
        var context = access.authorize(merchantId, MerchantPermission.READ);
        return ApiResponse.success(orders.listOrders(context.merchantId(), before));
    }

    @GetMapping(PATH)
    ApiResponse<TenantOrderView> getOrder(@PathVariable Long merchantId, @PathVariable Long orderId) {
        var context = access.authorize(merchantId, MerchantPermission.READ);
        if (orderId <= 0) {
            throw new BusinessException(ErrorCode.BAD_REQUEST);
        }
        return ApiResponse.success(orders.getOrder(context.merchantId(), orderId));
    }

    @PostMapping(COLLECTION_PATH)
    ApiResponse<TenantOrderView> createOrder(@PathVariable Long merchantId, @RequestHeader HttpHeaders headers,
            @RequestBody CreateTenantOrderCommand command) {
        var context = access.authorize(merchantId, MerchantPermission.WRITE);
        var keys = headers.get("Idempotency-Key");
        if (keys == null || keys.size() != 1 || !UUID_HEADER.matcher(keys.getFirst()).matches()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST);
        }
        return ApiResponse.success(commands.createIdempotently(
                context.merchantId(), UUID.fromString(keys.getFirst()), command));
    }

    @PostMapping(CANCEL_PATH)
    ApiResponse<TenantOrderView> cancelOrder(@PathVariable Long merchantId, @PathVariable Long orderId) {
        var context = access.authorize(merchantId, MerchantPermission.WRITE);
        return ApiResponse.success(commands.cancelCreated(context.merchantId(), orderId));
    }

    @ExceptionHandler({MethodArgumentTypeMismatchException.class, HttpMessageNotReadableException.class,
            HttpMediaTypeNotSupportedException.class, IllegalArgumentException.class})
    ResponseEntity<ApiResponse<Void>> invalidRequest() {
        return ResponseEntity.badRequest().body(
                ApiResponse.error(ErrorCode.BAD_REQUEST.getCode(), ErrorCode.BAD_REQUEST.getMessage()));
    }
}
