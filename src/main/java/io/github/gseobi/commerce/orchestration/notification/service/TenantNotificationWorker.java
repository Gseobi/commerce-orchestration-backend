package io.github.gseobi.commerce.orchestration.notification.service;

import io.github.gseobi.commerce.orchestration.notification.api.TenantNotificationTransport;
import io.github.gseobi.commerce.orchestration.notification.api.TenantNotificationTransport.Outcome;
import io.github.gseobi.commerce.orchestration.notification.entity.NotificationEventStatus;
import io.github.gseobi.commerce.orchestration.notification.service.TenantNotificationDeliveryStore.Claim;
import java.time.Duration;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
class TenantNotificationWorker {

    private static final int MAX_ATTEMPTS = 3;
    private static final Duration INITIAL_RETRY_DELAY = Duration.ofSeconds(30);

    private final TenantNotificationDeliveryStore store;

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public boolean processNext(TenantNotificationTransport transport) {
        var pending = store.claimNext();
        if (pending.isEmpty()) {
            return false;
        }

        Claim claim = pending.orElseThrow();
        var request = claim.request();
        if (request.recipientReference() == null) {
            store.complete(claim, NotificationEventStatus.MANUAL_INTERVENTION_REQUIRED,
                    "DELIVERY_RECIPIENT_MISSING", claim.retryCount(), null);
            return true;
        }
        var eligibility = store.checkDispatch(claim);
        if (eligibility == TenantNotificationDeliveryStore.DispatchCheck.PAUSED) {
            // Keep the pinned recipient and attempt budget. Claim filtering handles the next allowed poll.
            store.complete(claim, NotificationEventStatus.RETRY_SCHEDULED, null, claim.retryCount(), Duration.ZERO);
            return true;
        }
        if (eligibility == TenantNotificationDeliveryStore.DispatchCheck.INACTIVE) {
            store.complete(claim, NotificationEventStatus.MANUAL_INTERVENTION_REQUIRED,
                    "DELIVERY_RECIPIENT_INACTIVE", claim.retryCount(), null);
            return true;
        }

        Outcome outcome = send(transport, claim);
        switch (outcome) {
            case ACCEPTED -> store.complete(claim, NotificationEventStatus.SENT, null, claim.retryCount(), null);
            case RETRYABLE_NOT_ACCEPTED -> scheduleRetry(claim);
            case PERMANENTLY_REJECTED -> store.complete(claim, NotificationEventStatus.MANUAL_INTERVENTION_REQUIRED,
                    "DELIVERY_REJECTED", claim.retryCount(), null);
            case UNKNOWN -> store.complete(claim, NotificationEventStatus.MANUAL_INTERVENTION_REQUIRED,
                    "DELIVERY_OUTCOME_UNKNOWN", claim.retryCount(), null);
        }
        return true;
    }

    private Outcome send(TenantNotificationTransport transport, Claim claim) {
        try {
            return Objects.requireNonNullElse(transport.send(claim.request()), Outcome.UNKNOWN);
        } catch (RuntimeException ignored) {
            // An exception cannot prove the remote side did not accept the request.
            return Outcome.UNKNOWN;
        }
    }

    private void scheduleRetry(Claim claim) {
        int attempts = claim.retryCount() + 1;
        if (attempts >= MAX_ATTEMPTS) {
            store.complete(claim, NotificationEventStatus.MANUAL_INTERVENTION_REQUIRED,
                    "DELIVERY_RETRY_EXHAUSTED", attempts, null);
            return;
        }
        store.complete(claim, NotificationEventStatus.RETRY_SCHEDULED, "DELIVERY_NOT_ACCEPTED", attempts,
                INITIAL_RETRY_DELAY.multipliedBy(1L << (attempts - 1)));
    }
}
