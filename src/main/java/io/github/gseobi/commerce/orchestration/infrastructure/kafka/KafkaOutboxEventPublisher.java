package io.github.gseobi.commerce.orchestration.infrastructure.kafka;

import io.github.gseobi.commerce.orchestration.config.OutboxProperties;
import io.github.gseobi.commerce.orchestration.outbox.api.OutboxEventPublisher;
import io.github.gseobi.commerce.orchestration.outbox.api.OutboxPublishResult;
import io.github.gseobi.commerce.orchestration.outbox.api.OutboxPublishMessage;
import java.util.concurrent.TimeUnit;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class KafkaOutboxEventPublisher implements OutboxEventPublisher {

    private static final int MAX_FAILURE_REASON_LENGTH = 1000;

    private final KafkaTemplate<String, String> kafkaTemplate;
    private final OutboxProperties outboxProperties;

    @Override
    public OutboxPublishResult publish(OutboxPublishMessage message) {
        long timeoutMillis = outboxProperties.publishTimeout().toMillis();
        if (timeoutMillis <= 0) {
            throw new IllegalArgumentException("Kafka publish timeout must be at least 1 ms");
        }
        try {
            SendResult<String, String> result = kafkaTemplate
                    .send(message.topic(), String.valueOf(message.orderId()), message.payload())
                    .get(timeoutMillis, TimeUnit.MILLISECONDS);
            if (result != null) {
                return OutboxPublishResult.success();
            }
            return OutboxPublishResult.failure("PublishResultNull", "Kafka publish result was null.");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return OutboxPublishResult.failure("InterruptedException", "Kafka publish outcome unknown");
        } catch (Exception exception) {
            return OutboxPublishResult.failure(
                    exception.getClass().getSimpleName(),
                    buildFailureReason(exception)
            );
        }
    }

    private String buildFailureReason(Exception exception) {
        String message = exception.getMessage();
        if (message == null || message.isBlank()) {
            message = exception.getClass().getName();
        }
        return message.length() > MAX_FAILURE_REASON_LENGTH
                ? message.substring(0, MAX_FAILURE_REASON_LENGTH)
                : message;
    }
}
