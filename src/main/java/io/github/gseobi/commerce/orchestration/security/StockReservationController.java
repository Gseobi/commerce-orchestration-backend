package io.github.gseobi.commerce.orchestration.security;

import io.github.gseobi.commerce.orchestration.common.api.ApiResponse;
import io.github.gseobi.commerce.orchestration.common.error.BusinessException;
import io.github.gseobi.commerce.orchestration.common.error.ErrorCode;
import io.github.gseobi.commerce.orchestration.inventory.api.ReservationQuery;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantPermission;
import io.github.gseobi.commerce.orchestration.order.api.TenantOrderQuery;
import java.util.List;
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
class StockReservationController {
    static final String PATH = "/api/merchants/{merchantId}/orders/{orderId}/reservations";
    private final MerchantRequestAccessAdapter access;
    private final TenantOrderQuery orders;
    private final ReservationQuery reservations;

    @GetMapping(PATH)
    ResponseEntity<ApiResponse<List<ReservationQuery.Item>>> history(@PathVariable long merchantId,
            @PathVariable long orderId) {
        var context = access.authorize(merchantId, MerchantPermission.READ);
        if (orderId <= 0) throw new BusinessException(ErrorCode.BAD_REQUEST);
        orders.getOrder(context.merchantId(), orderId);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(ApiResponse.success(reservations.find(context.merchantId(), orderId)));
    }
}
