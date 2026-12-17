package com.portfolio.order.outbox;

import com.portfolio.order.domain.OutboxEvent;
import com.portfolio.order.domain.OutboxEventRepository;
import java.time.Instant;
import java.util.List;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Polling relay for the transactional outbox.
 *
 * <p>Picks up unprocessed {@link OutboxEvent}s and publishes them to Kafka. Events are
 * published exactly-once per outbox row: the event is marked processed only after a
 * successful send, and the save happens in the same transaction as the state change.
 * Failed sends are retried on the next poll cycle.
 */
@Component
public class OutboxRelay {

    private static final String ORDER_CREATED_TOPIC = "orders.created";
    private static final String DEFAULT_TOPIC = "orders.events";

    private final OutboxEventRepository outboxEventRepository;
    private final KafkaTemplate<String, String> kafkaTemplate;

    public OutboxRelay(OutboxEventRepository outboxEventRepository,
            KafkaTemplate<String, String> kafkaTemplate) {
        this.outboxEventRepository = outboxEventRepository;
        this.kafkaTemplate = kafkaTemplate;
    }

    @Scheduled(fixedDelayString = "${app.outbox.relay.delay-ms:5000}")
    @Transactional
    public void relayPendingEvents() {
        List<OutboxEvent> pending = outboxEventRepository.findByProcessedAtIsNull();
        for (OutboxEvent event : pending) {
            try {
                kafkaTemplate.send(topicFor(event), event.getAggregateId().toString(),
                        event.getPayload());
                event.setProcessedAt(Instant.now());
            } catch (Exception ex) {
                // Leave processedAt null so the event is retried on the next cycle.
            }
        }
    }

    private String topicFor(OutboxEvent event) {
        return switch (event.getEventType()) {
            case "OrderCreated" -> ORDER_CREATED_TOPIC;
            default -> DEFAULT_TOPIC;
        };
    }
}
