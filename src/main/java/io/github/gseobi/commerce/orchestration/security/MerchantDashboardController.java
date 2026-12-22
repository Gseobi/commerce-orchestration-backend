package io.github.gseobi.commerce.orchestration.security;

import io.github.gseobi.commerce.orchestration.common.api.ApiResponse;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantPermission;
import io.github.gseobi.commerce.orchestration.orchestration.dashboard.MerchantDashboard;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.security.mode", havingValue = "oidc")
class MerchantDashboardController {
    static final String PATH = "/api/merchants/{merchantId}/dashboard";
    private final MerchantRequestAccessAdapter access;
    private final MerchantDashboard dashboard;

    @GetMapping(PATH)
    ResponseEntity<ApiResponse<MerchantDashboard.Snapshot>> read(@PathVariable long merchantId) {
        var context = access.authorize(merchantId, MerchantPermission.READ);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(ApiResponse.success(dashboard.read(context.merchantId())));
    }
}
