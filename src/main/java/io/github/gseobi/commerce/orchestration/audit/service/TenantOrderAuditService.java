package io.github.gseobi.commerce.orchestration.audit.service;

import io.github.gseobi.commerce.orchestration.audit.api.TenantOrderAuditRecorder;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
class TenantOrderAuditService implements TenantOrderAuditRecorder {

    private final JdbcClient jdbc;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordPaymentPrepared(long merchantId, long orderId) {
        record(merchantId, orderId, "TENANT_PAYMENT_PREPARED", "Internal payment prepared; provider not called.");
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordPaymentApproved(long merchantId, long orderId) {
        record(merchantId, orderId, "TENANT_PAYMENT_APPROVED", "Verified payment approval recorded.");
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordPaymentFailed(long merchantId, long orderId) {
        record(merchantId, orderId, "TENANT_PAYMENT_FAILED", "Verified definitive payment failure recorded.");
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordStockShortageRequeued(long merchantId, long orderId, long outboxId, long deadLetterVersion,
            String actorId) {
        record(merchantId, orderId, "TENANT_STOCK_SHORTAGE_REQUEUED",
                "outboxId=%d deadLetterVersion=%d actorId=%s".formatted(outboxId, deadLetterVersion, actorId));
    }


    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordSettlementRequeued(long merchantId, long orderId, long outboxId, long deadLetterVersion,
            String actorId) {
        record(merchantId, orderId, "TENANT_SETTLEMENT_REQUEUED",
                "outboxId=%d deadLetterVersion=%d actorId=%s".formatted(outboxId, deadLetterVersion, actorId));
    }

    private void record(long merchantId, long orderId, String action, String detail) {
        jdbc.sql("""
                insert into audit_logs (ownership_mode, merchant_id, order_id, action, detail, created_at, updated_at)
                values ('TENANT', :merchantId, :orderId, :action, :detail, statement_timestamp(), statement_timestamp())
                """)
                .param("merchantId", merchantId)
                .param("orderId", orderId)
                .param("action", action)
                .param("detail", detail)
                .update();
    }
}
