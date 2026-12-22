package io.github.gseobi.commerce.orchestration.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.gseobi.commerce.orchestration.catalog.api.TenantCatalogApplication;
import io.github.gseobi.commerce.orchestration.common.api.ApiResponse;
import io.github.gseobi.commerce.orchestration.common.error.BusinessException;
import io.github.gseobi.commerce.orchestration.common.error.ErrorCode;
import io.github.gseobi.commerce.orchestration.inventory.api.TenantStockBalances;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantPermission;
import jakarta.servlet.http.HttpServletRequest;
import java.util.HashMap;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestController
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.security.mode", havingValue = "oidc")
class MerchantRegistrationController {
    static final String PRODUCTS = "/api/merchants/{merchantId}/catalog/products";
    static final String SKUS = PRODUCTS + "/{productId}/skus";
    static final String NAME = PRODUCTS + "/{productId}/name";
    static final String STOCK = "/api/merchants/{merchantId}/stores/{storeId}/skus/{skuId}/balance";

    private final MerchantRequestAccessAdapter access;
    private final TenantCatalogApplication catalog;
    private final TenantStockBalances balances;
    private final ObjectMapper mapper;

    @PostMapping(PRODUCTS)
    ApiResponse<TenantCatalogApplication.Created> create(@PathVariable long merchantId, HttpServletRequest request) {
        long merchant = access.authorize(merchantId, MerchantPermission.WRITE).merchantId();
        var body = MerchantJsonBody.readCatalog(request, mapper);
        if (body.size() != (body.has("options") ? 5 : 4) || !body.path("name").isTextual()) throw invalid();
        validateSku(body);
        return ApiResponse.success(catalog.createProduct(merchant, body.get("name").textValue(),
                body.get("code").textValue(), body.get("unitPrice").decimalValue(), body.get("currency").textValue(), options(body)));
    }

    @PostMapping(SKUS)
    ApiResponse<TenantCatalogApplication.Created> add(@PathVariable long merchantId, @PathVariable long productId,
            HttpServletRequest request) {
        long merchant = access.authorize(merchantId, MerchantPermission.WRITE).merchantId();
        var body = MerchantJsonBody.readCatalog(request, mapper);
        if (productId <= 0 || body.size() != (body.has("options") ? 4 : 3)) throw invalid();
        validateSku(body);
        long sku = catalog.registerSku(merchant, productId, body.get("code").textValue(),
                body.get("unitPrice").decimalValue(), body.get("currency").textValue(), options(body));
        return ApiResponse.success(new TenantCatalogApplication.Created(Long.toString(productId), Long.toString(sku)));
    }

    @PutMapping(NAME)
    ResponseEntity<Void> rename(@PathVariable long merchantId, @PathVariable long productId,
            HttpServletRequest request) {
        long merchant = access.authorize(merchantId, MerchantPermission.WRITE).merchantId();
        var body = MerchantJsonBody.read(request, mapper);
        if (productId <= 0 || body.size() != 2 || !body.path("previousName").isTextual()
                || !body.path("name").isTextual()) throw invalid();
        catalog.rename(merchant, productId, body.get("previousName").textValue(), body.get("name").textValue());
        return ResponseEntity.noContent().build();
    }

    @PostMapping(STOCK)
    ResponseEntity<Void> open(@PathVariable long merchantId, @PathVariable long storeId, @PathVariable long skuId,
            HttpServletRequest request) {
        long merchant = access.authorize(merchantId, MerchantPermission.WRITE).merchantId();
        var body = MerchantJsonBody.read(request, mapper);
        var quantity = body.path("initialOnHand");
        if (storeId <= 0 || skuId <= 0 || body.size() != 1 || !quantity.isIntegralNumber()
                || !quantity.canConvertToLong() || quantity.longValue() < 0) throw invalid();
        if (!balances.open(merchant, storeId, skuId, quantity.longValue())) throw invalid();
        return ResponseEntity.noContent().build();
    }

    private static Map<String, String> options(JsonNode body) {
        if (!body.has("options")) return Map.of();
        var node = body.get("options");
        if (!node.isObject() || node.size() > 8) throw invalid();
        Map<String, String> options = new HashMap<>();
        node.fields().forEachRemaining(entry -> {
            if (!entry.getValue().isTextual()) throw invalid();
            options.put(entry.getKey(), entry.getValue().textValue());
        });
        return options;
    }

    private static void validateSku(JsonNode body) {
        if (!body.path("code").isTextual() || !body.path("currency").isTextual()
                || !body.path("unitPrice").isNumber()) throw invalid();
    }

    private static BusinessException invalid() {
        return new BusinessException(ErrorCode.BAD_REQUEST);
    }

    @ExceptionHandler({IllegalArgumentException.class, MethodArgumentTypeMismatchException.class})
    ResponseEntity<ApiResponse<Void>> invalidRequest() {
        return ResponseEntity.badRequest().body(ApiResponse.error(ErrorCode.BAD_REQUEST.getCode(),
                ErrorCode.BAD_REQUEST.getMessage()));
    }
}
