package io.github.gseobi.commerce.orchestration.payment.provider;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.gseobi.commerce.orchestration.payment.api.TenantPaymentApprovalVerifier;
import io.github.gseobi.commerce.orchestration.payment.api.TenantTossConfirmation;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@RequiredArgsConstructor
@Transactional(propagation = Propagation.NEVER)
class ContractPaymentVerifier implements TenantPaymentApprovalVerifier, TenantTossConfirmation {
    private final ContractRoutes routes;
    private final ProviderHttp http;

    @Override
    public Result submit(long merchantId, long orderId, long paymentId, UUID requestId, String paymentKey) {
        if (requestId == null || !identifier(paymentKey)) {
            return Result.REJECTED;
        }
        var route = routes.ready(merchantId, orderId, paymentId)
                .filter(r -> r.request().equals(requestId) && "toss-payments".equals(r.scope().provider()))
                .orElse(null);
        if (route == null || !configured(route)) {
            return Result.REJECTED;
        }
        if (routes.claim(route)) {
            try {
                http.confirm(route, route.setting("SECRET"), paymentKey);
            } catch (RuntimeException unavailable) {
                // No retry or error-body forwarding. Resolve from the original order ID.
                return Result.LOOKUP_REQUIRED;
            }
        }
        return Result.LOOKUP_REQUIRED;
    }

    @Override
    public Optional<Evidence> verify(Candidate candidate) {
        if (!"KRW".equals(candidate.currency()) || candidate.amount() == null) {
            return Optional.empty();
        }
        return routes.ready(candidate.merchantId(), candidate.orderId(), candidate.paymentId())
                .filter(r -> r.amount().compareTo(candidate.amount()) == 0 && configured(r))
                .flatMap(this::lookup)
                .map(reference -> new Evidence(candidate, reference));
    }

    private Optional<String> lookup(ContractRoutes.Route route) {
        Optional<JsonNode> response;
        try {
            response = http.lookup(route, route.setting("SECRET"));
        } catch (RuntimeException unavailable) {
            return Optional.empty();
        }
        return response.filter(body -> matches(route, body))
                .map(body -> body.path(isToss(route) ? "paymentKey" : "transactionId").textValue())
                .filter(this::identifier)
                .filter(reference -> routes.active(route));
    }

    private boolean matches(ContractRoutes.Route route, JsonNode body) {
        if (!"KRW".equals(body.path("currency").textValue())) {
            return false;
        }
        String request = route.request().toString();
        if (isToss(route)) {
            return "DONE".equals(body.path("status").textValue())
                    && request.equals(body.path("orderId").textValue())
                    && route.setting("MID").equals(body.path("mId").textValue())
                    && exact(body.path("totalAmount"), route)
                    && exact(body.path("balanceAmount"), route);
        }
        var channel = body.path("channel");
        var amount = body.path("amount");
        return "PAID".equals(body.path("status").textValue())
                && request.equals(body.path("id").textValue())
                && route.setting("STORE_ID").equals(body.path("storeId").textValue())
                && "LIVE".equals(channel.path("type").textValue())
                && route.setting("CHANNEL_KEY").equals(channel.path("key").textValue())
                && exact(amount.path("total"), route)
                && amount.path("cancelled").isIntegralNumber() && amount.path("cancelled").bigIntegerValue().signum() == 0;
    }

    private boolean exact(JsonNode amount, ContractRoutes.Route route) {
        return amount.isIntegralNumber() && amount.decimalValue().compareTo(route.amount()) == 0;
    }

    private boolean configured(ContractRoutes.Route route) {
        String secret = route.setting("SECRET");
        if (secret == null || secret.isBlank() || secret.chars().anyMatch(Character::isISOControl)) {
            return false;
        }
        if (isToss(route)) {
            return secret.startsWith("live_") && identifier(route.setting("MID"));
        }
        return "portone-v2".equals(route.scope().provider())
                && identifier(route.setting("STORE_ID")) && identifier(route.setting("CHANNEL_KEY"));
    }

    private boolean identifier(String value) {
        // Existing provider_transaction_id and the approval coordinator accept at most 100 characters.
        return value != null && !value.isBlank() && value.length() <= 100 && value.equals(value.strip())
                && value.chars().noneMatch(Character::isISOControl);
    }

    private boolean isToss(ContractRoutes.Route route) {
        return "toss-payments".equals(route.scope().provider());
    }
}
