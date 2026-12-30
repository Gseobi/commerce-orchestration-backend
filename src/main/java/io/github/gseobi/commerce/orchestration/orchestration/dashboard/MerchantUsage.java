package io.github.gseobi.commerce.orchestration.orchestration.dashboard;

public interface MerchantUsage {
    record Summary(String date, long orders, long events, long payloadBytes, String estimatedKrw) {}
    Summary today(long merchantId);
}
