package io.github.gseobi.commerce.orchestration.merchant.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.gseobi.commerce.orchestration.common.error.BusinessException;
import io.github.gseobi.commerce.orchestration.common.error.ErrorCode;
import io.github.gseobi.commerce.orchestration.merchant.api.OrderHours;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class MerchantOrderHoursTest {
    private static final String PREFIX = "app.order-hours.merchants[42].";
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(MerchantOrderHours.class);

    @Test
    void defaultsToUnrestrictedAndUsesLocalStoreTimeOnlyForConfiguredMerchant() {
        Instant opens = Instant.parse("2026-12-28T00:00:00Z");
        runner.run(context -> context.getBean(OrderHours.class).requireOpen(42, "UTC", opens));
        runner.withPropertyValues(PREFIX + "days=MONDAY,TUESDAY", PREFIX + "opens=09:00",
                PREFIX + "closes=18:00", PREFIX + "holidays=2026-12-29").run(context -> {
            var hours = context.getBean(OrderHours.class);
            hours.requireOpen(42, "Asia/Seoul", opens);
            hours.requireOpen(43, "UTC", opens);
            closed(hours, "UTC", opens);
            closed(hours, "Asia/Seoul", opens.plusSeconds(9 * 3600));
            closed(hours, "Asia/Seoul", opens.plusSeconds(86400));
            closed(hours, "Asia/Seoul", opens.plusSeconds(2 * 86400));
        });
    }

    @Test
    void overnightWindowHonorsOpeningWeekdayAndBothHolidayBoundaries() {
        var overnight = runner.withPropertyValues(PREFIX + "days=MONDAY", PREFIX + "opens=22:00",
                PREFIX + "closes=02:00");
        Instant tail = Instant.parse("2026-12-29T01:59:59Z");
        overnight.run(context -> {
            var hours = context.getBean(OrderHours.class);
            hours.requireOpen(42, "UTC", tail);
            closed(hours, "UTC", tail.plusSeconds(1));
            closed(hours, "UTC", tail.minusSeconds(86400));
        });
        for (String holiday : new String[]{"2026-12-28", "2026-12-29"}) {
            overnight.withPropertyValues(PREFIX + "holidays=" + holiday)
                    .run(context -> closed(context.getBean(OrderHours.class), "UTC", tail));
        }
    }

    @Test
    void invalidWindowDoesNotSilentlyDisableThePolicy() {
        runner.withPropertyValues(PREFIX + "days=MONDAY", PREFIX + "opens=10:00", PREFIX + "closes=10:00")
                .run(context -> assertThat(context).hasFailed());
    }

    private static void closed(OrderHours hours, String timezone, Instant time) {
        assertThatThrownBy(() -> hours.requireOpen(42, timezone, time))
                .isInstanceOfSatisfying(BusinessException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.ORDER_ACCEPTANCE_CLOSED));
    }
}
