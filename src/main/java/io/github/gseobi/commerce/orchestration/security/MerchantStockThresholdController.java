package io.github.gseobi.commerce.orchestration.security;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import io.github.gseobi.commerce.orchestration.common.api.ApiResponse;
import io.github.gseobi.commerce.orchestration.common.error.BusinessException;
import io.github.gseobi.commerce.orchestration.common.error.ErrorCode;
import io.github.gseobi.commerce.orchestration.inventory.api.TenantStockShortages;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantPermission;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestController
@ConditionalOnProperty(name = "app.security.mode", havingValue = "oidc")
class MerchantStockThresholdController {

    static final String PATH = "/api/merchants/{merchantId}/stores/{storeId}/skus/{skuId}/shortage-threshold";
    private static final int MAX_BODY_BYTES = 1024;

    private final MerchantRequestAccessAdapter access;
    private final TenantStockShortages shortages;
    private final ObjectReader requestReader;

    MerchantStockThresholdController(MerchantRequestAccessAdapter access,
            TenantStockShortages shortages, ObjectMapper objectMapper) {
        this.access = access;
        this.shortages = shortages;
        this.requestReader = objectMapper.readerFor(JsonNode.class)
                .with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY,
                        DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    }

    @GetMapping(PATH)
    ApiResponse<Threshold> get(@PathVariable long merchantId, @PathVariable long storeId, @PathVariable long skuId) {
        long merchant = authorize(merchantId, storeId, skuId, MerchantPermission.READ);
        long value = shortages.threshold(merchant, storeId, skuId)
                .orElseThrow(() -> new BusinessException(ErrorCode.STOCK_THRESHOLD_NOT_FOUND));
        return ApiResponse.success(new Threshold(value));
    }

    @PutMapping(PATH)
    ApiResponse<Threshold> configure(@PathVariable long merchantId, @PathVariable long storeId,
            @PathVariable long skuId, HttpServletRequest request) {
        long merchant = authorize(merchantId, storeId, skuId, MerchantPermission.WRITE);
        long value = readThreshold(request);
        if (!shortages.configure(merchant, storeId, skuId, value)) {
            throw new BusinessException(ErrorCode.STOCK_THRESHOLD_NOT_FOUND);
        }
        return ApiResponse.success(new Threshold(value));
    }

    @DeleteMapping(PATH)
    ResponseEntity<Void> disable(@PathVariable long merchantId, @PathVariable long storeId, @PathVariable long skuId) {
        long merchant = authorize(merchantId, storeId, skuId, MerchantPermission.WRITE);
        shortages.disable(merchant, storeId, skuId);
        return ResponseEntity.noContent().build();
    }

    private long authorize(long merchantId, long storeId, long skuId, MerchantPermission permission) {
        var context = access.authorize(merchantId, permission);
        if (storeId <= 0 || skuId <= 0) {
            throw new BusinessException(ErrorCode.BAD_REQUEST);
        }
        return context.merchantId();
    }

    record Threshold(long threshold) {}

    private long readThreshold(HttpServletRequest request) {
        try {
            String contentType = request.getContentType();
            if (contentType == null
                    || !MediaType.APPLICATION_JSON.equalsTypeAndSubtype(MediaType.parseMediaType(contentType))) {
                throw new BusinessException(ErrorCode.BAD_REQUEST);
            }
            byte[] body = request.getInputStream().readNBytes(MAX_BODY_BYTES + 1);
            if (body.length > MAX_BODY_BYTES) {
                throw new BusinessException(ErrorCode.BAD_REQUEST);
            }
            JsonNode input = requestReader.readValue(body);
            if (input == null || !input.isObject() || input.size() != 1 || !input.path("threshold").isIntegralNumber()
                    || !input.path("threshold").canConvertToLong() || input.path("threshold").longValue() < 0) {
                throw new BusinessException(ErrorCode.BAD_REQUEST);
            }
            return input.path("threshold").longValue();
        } catch (IOException | IllegalArgumentException exception) {
            throw new BusinessException(ErrorCode.BAD_REQUEST);
        }
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ResponseEntity<ApiResponse<Void>> invalidPath() {
        return ResponseEntity.badRequest().cacheControl(CacheControl.noStore())
                .body(ApiResponse.error(ErrorCode.BAD_REQUEST.getCode(), ErrorCode.BAD_REQUEST.getMessage()));
    }
}
