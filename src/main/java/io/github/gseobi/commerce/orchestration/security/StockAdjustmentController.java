package io.github.gseobi.commerce.orchestration.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.gseobi.commerce.orchestration.common.api.ApiResponse;
import io.github.gseobi.commerce.orchestration.common.error.BusinessException;
import io.github.gseobi.commerce.orchestration.common.error.ErrorCode;
import io.github.gseobi.commerce.orchestration.inventory.api.StockAdjustments;
import io.github.gseobi.commerce.orchestration.inventory.api.StockAdjustments.Change;
import io.github.gseobi.commerce.orchestration.inventory.api.StockAdjustments.Kind;
import io.github.gseobi.commerce.orchestration.inventory.api.StockAdjustments.Scope;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantPermission;
import jakarta.servlet.http.HttpServletRequest;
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
class StockAdjustmentController {
    static final String PATH = "/api/merchants/{merchantId}/stores/{storeId}/skus/{skuId}/adjustments";
    private final MerchantRequestAccessAdapter access;
    private final StockAdjustments adjustments;
    private final ObjectMapper mapper;

    @PostMapping(PATH)
    ResponseEntity<Void> change(@PathVariable long merchantId, @PathVariable long storeId,
            @PathVariable long skuId, HttpServletRequest request) {
        var context = access.authorize(merchantId, MerchantPermission.WRITE);
        var body = MerchantJsonBody.read(request, mapper);
        if (storeId <= 0 || skuId <= 0 || body.size() != 4 || !body.path("kind").isTextual()
                || !body.path("reference").isTextual()) throw new BusinessException(ErrorCode.BAD_REQUEST);
        var change = new Change(body.get("reference").textValue(), Kind.valueOf(body.get("kind").textValue()),
                number(body.path("quantity")), number(body.path("expected")));
        adjustments.apply(new Scope(context.merchantId(), storeId, skuId), context.actorId(), change);
        return ResponseEntity.noContent().build();
    }

    private long number(JsonNode value) {
        if (!value.isIntegralNumber() || !value.canConvertToLong()) throw new BusinessException(ErrorCode.BAD_REQUEST);
        return value.longValue();
    }

    @GetMapping(PATH)
    ApiResponse<List<StockAdjustments.Entry>> history(@PathVariable long merchantId, @PathVariable long storeId,
            @PathVariable long skuId, @RequestParam(defaultValue = "0") long before) {
        var context = access.authorize(merchantId, MerchantPermission.READ);
        if (storeId <= 0 || skuId <= 0 || before < 0) throw new BusinessException(ErrorCode.BAD_REQUEST);
        return ApiResponse.success(adjustments.history(new Scope(context.merchantId(), storeId, skuId), before));
    }

    @ExceptionHandler({IllegalArgumentException.class, MethodArgumentTypeMismatchException.class})
    ResponseEntity<ApiResponse<Void>> invalid() {
        return ResponseEntity.badRequest().body(ApiResponse.error(ErrorCode.BAD_REQUEST.getCode(),
                ErrorCode.BAD_REQUEST.getMessage()));
    }
}
