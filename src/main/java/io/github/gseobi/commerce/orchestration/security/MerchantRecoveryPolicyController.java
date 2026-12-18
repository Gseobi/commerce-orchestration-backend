package io.github.gseobi.commerce.orchestration.security;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PutMapping;
import io.github.gseobi.commerce.orchestration.order.api.OrderRecovery;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestController
@ConditionalOnProperty(name = "app.security.mode", havingValue = "oidc")
@lombok.RequiredArgsConstructor
class MerchantRecoveryPolicyController {
    static final String PATH = "/api/merchants/{merchantId}/recovery-policy";
    private final MerchantRequestAccessAdapter access;
    private final OrderRecovery recovery;

    private final ObjectMapper mapper;

    static final String HISTORY = "/api/merchants/{merchantId}/orders/{orderId}/recovery-decisions";

    @GetMapping(HISTORY)
    ResponseEntity<ApiResponse<java.util.List<OrderRecovery.Entry>>> history(
            @PathVariable long merchantId, @PathVariable long orderId,
            @RequestParam(required = false) Long before, @RequestParam(defaultValue = "20") int limit) {
        var entries = recovery.history(merchantId, access.trustedActorId(), orderId, before, limit);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.success(entries));
    }

    @GetMapping(PATH)
    ResponseEntity<ApiResponse<OrderRecovery.Policy>> get(@PathVariable long merchantId) {
        var policy = recovery.current(merchantId, access.trustedActorId());
        if (policy.isEmpty()) {
            return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.success(policy.get()));
    }

    @PutMapping(PATH)
    ResponseEntity<Void> publish(@PathVariable long merchantId, HttpServletRequest request) {
        var context = access.authorize(merchantId, MerchantPermission.WRITE);
        var input = read(request);
        if (!recovery.publish(context.merchantId(), context.actorId(), input.version(), input.maxSettlementRetries())) {
            throw new BusinessException(ErrorCode.RECOVERY_POLICY_CONFLICT);
        }
        return ResponseEntity.noContent().build();
    }

    private OrderRecovery.Policy read(HttpServletRequest request) {
        try {
            String type = request.getContentType();
            if (type == null
                    || !MediaType.APPLICATION_JSON.equalsTypeAndSubtype(MediaType.parseMediaType(type))) {
                throw new BusinessException(ErrorCode.BAD_REQUEST);
            }
            byte[] body = request.getInputStream().readNBytes(1025);
            if (body.length > 1024) {
                throw new BusinessException(ErrorCode.BAD_REQUEST);
            }
            JsonNode input = mapper.readerFor(JsonNode.class)
                    .with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY,
                            DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .readValue(body);
            if (input == null || !input.isObject() || input.size() != 2
                    || !input.path("version").isIntegralNumber() || !input.path("version").canConvertToLong()
                    || input.path("version").longValue() < 0 || input.path("version").longValue() == Long.MAX_VALUE
                    || !input.path("maxSettlementRetries").isIntegralNumber()
                    || !input.path("maxSettlementRetries").canConvertToInt()
                    || input.path("maxSettlementRetries").intValue() < 0) {
                throw new BusinessException(ErrorCode.BAD_REQUEST);
            }
            return new OrderRecovery.Policy(input.get("version").longValue(), input.get("maxSettlementRetries").intValue());
        } catch (IOException | IllegalArgumentException ex) {
            throw new BusinessException(ErrorCode.BAD_REQUEST);
        }
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ResponseEntity<ApiResponse<Void>> invalidPath() {
        return ResponseEntity.badRequest().cacheControl(CacheControl.noStore())
                .body(ApiResponse.error(ErrorCode.BAD_REQUEST.getCode(), ErrorCode.BAD_REQUEST.getMessage()));
    }
}
