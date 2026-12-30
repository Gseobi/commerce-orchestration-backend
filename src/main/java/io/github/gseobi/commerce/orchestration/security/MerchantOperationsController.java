package io.github.gseobi.commerce.orchestration.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.gseobi.commerce.orchestration.common.api.ApiResponse;
import io.github.gseobi.commerce.orchestration.common.error.BusinessException;
import io.github.gseobi.commerce.orchestration.common.error.ErrorCode;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantPermission;
import io.github.gseobi.commerce.orchestration.merchant.api.OrderHoursManagement;
import io.github.gseobi.commerce.orchestration.merchant.api.OrderHoursManagement.Hours;
import io.github.gseobi.commerce.orchestration.orchestration.dashboard.MerchantUsage;
import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.security.mode", havingValue = "oidc")
class MerchantOperationsController {
    static final String HOURS = "/api/merchants/{merchantId}/order-hours";
    static final String USAGE = "/api/merchants/{merchantId}/usage";
    private final MerchantRequestAccessAdapter access;
    private final OrderHoursManagement hours;
    private final MerchantUsage usage;
    private final ObjectMapper mapper;

    @GetMapping(USAGE)
    ResponseEntity<ApiResponse<MerchantUsage.Summary>> usage(@PathVariable long merchantId) {
        var context = access.authorize(merchantId, MerchantPermission.READ);
        return response(usage.today(context.merchantId()));
    }

    @GetMapping(HOURS)
    ResponseEntity<ApiResponse<Hours>> current(@PathVariable long merchantId) {
        return response(hours.current(merchantId, access.trustedActorId()));
    }

    @PutMapping(HOURS)
    ResponseEntity<ApiResponse<Hours>> publish(@PathVariable long merchantId, HttpServletRequest request) {
        var context = access.authorize(merchantId, MerchantPermission.WRITE);
        JsonNode input = MerchantJsonBody.readCatalog(request, mapper);
        JsonNode version = input.path("version");
        if (input.size() != 6 || !version.isIntegralNumber() || !version.canConvertToLong()
                || !input.path("enabled").isBoolean() || !input.path("opens").isTextual()
                || !input.path("closes").isTextual()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST);
        }
        var value = new Hours(version.longValue(), input.path("enabled").booleanValue(),
                strings(input.path("days")), input.path("opens").textValue(), input.path("closes").textValue(),
                strings(input.path("holidays")));
        return response(hours.publish(merchantId, context.actorId(), value));
    }

    private List<String> strings(JsonNode array) {
        if (!array.isArray()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST);
        }
        List<String> values = new ArrayList<>();
        for (JsonNode value : array) {
            if (!value.isTextual()) {
                throw new BusinessException(ErrorCode.BAD_REQUEST);
            }
            values.add(value.textValue());
        }
        return List.copyOf(values);
    }

    private <T> ResponseEntity<ApiResponse<T>> response(T value) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.success(value));
    }
}
