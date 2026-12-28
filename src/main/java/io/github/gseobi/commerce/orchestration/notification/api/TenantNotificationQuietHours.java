package io.github.gseobi.commerce.orchestration.notification.api;

import java.time.LocalTime;

/** Internal settlement notification policy. Caller must authorize merchant configuration changes. */
public interface TenantNotificationQuietHours {
    /** One daily half-open window in the merchant's named zone, with minute precision. */
    void configure(long merchantId, LocalTime start, LocalTime end);

    void disable(long merchantId);
}
