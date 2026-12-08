package io.github.gseobi.commerce.orchestration.merchant.api;

/** Transactional merchant validation for trusted internal use cases. */
public interface ActiveMerchantAccess {

    /** Requires a writable caller transaction and holds a shared lock on an active merchant. */
    void lockActiveMerchant(long merchantId);
}
