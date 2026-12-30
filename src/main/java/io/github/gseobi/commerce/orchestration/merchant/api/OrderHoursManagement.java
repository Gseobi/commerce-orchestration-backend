package io.github.gseobi.commerce.orchestration.merchant.api;

import java.util.List;

public interface OrderHoursManagement {
    record Hours(long version, boolean enabled, List<String> days, String opens, String closes,
                 List<String> holidays) {}
    Hours current(long merchant, String actor);
    Hours publish(long merchant, String actor, Hours input);
}
