package com.portfolio.inventory.consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.support.Acknowledgment;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.portfolio.inventory.domain.Inventory;
import com.portfolio.inventory.domain.InventoryRepository;
import com.portfolio.inventory.service.InventoryService;
import io.micrometer.tracing.Tracer;

/**
 * Unit test for {@link OrderEventConsumer}.
 *
 * <p>Verifies that consuming {@link OrderCreated} reserves inventory, consuming
 * {@link OrderCancelled} releases it, and duplicate events are handled idempotently.
 */
@ExtendWith(MockitoExtension.class)
class OrderEventConsumerTest {

    @Mock
    private InventoryRepository inventoryRepository;

    @Mock
    private InventoryService inventoryService;

    @Mock
    private Acknowledgment ack;

    @Mock
    private Tracer tracer;

    @Captor
    private ArgumentCaptor<String> ackCaptor;

    private ObjectMapper objectMapper;
    private OrderEventConsumer consumer;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        consumer = new OrderEventConsumer(inventoryService, objectMapper, tracer);
    }

    @Test
    void consumer_reservesAndReleasesInventory_idempotently() throws Exception {
        UUID orderId = UUID.randomUUID();
        String sku = "SKU-123";
        int qty = 5;
        String idempotencyKey = "key-1";

        // First OrderCreated: should reserve 5 units
        OrderCreated event = new OrderCreated(orderId, idempotencyKey, new BigDecimal("100.00"), "CREATED", sku, qty, "trace-123", "span-456");
        String payload = objectMapper.writeValueAsString(event);
        consumer.onOrderCreated(payload, null, ack);

        verify(inventoryService).reserve(sku, qty);
        verify(ack).acknowledge();

        // Duplicate OrderCreated (same orderId+sku): should be idempotent, no additional reservation
        consumer.onOrderCreated(payload, null, ack);

        verify(inventoryService, times(1)).reserve(sku, qty);
        verify(ack, times(2)).acknowledge();

        // OrderCancelled: should release 5 units
        OrderCancelled cancelledEvent = new OrderCancelled(orderId, sku, qty, "trace-123", "span-456");
        String cancelledPayload = objectMapper.writeValueAsString(cancelledEvent);
        consumer.onOrderCancelled(cancelledPayload, null, ack);

        verify(inventoryService).release(sku, qty);
        verify(ack, times(3)).acknowledge();
    }

    @Test
    void consumer_onOrderCreated_inventoryNotFound_createsNewWithReservation() throws Exception {
        UUID orderId = UUID.randomUUID();
        String sku = "SKU-NEW";
        int qty = 3;
        String idempotencyKey = "key-2";

        // No stubbing needed - the service handles auto-creation
        OrderCreated event = new OrderCreated(orderId, idempotencyKey, new BigDecimal("100.00"), "CREATED", sku, qty, "trace-123", "span-456");
        String payload = objectMapper.writeValueAsString(event);
        consumer.onOrderCreated(payload, null, ack);

        verify(inventoryService).reserve(sku, qty);
        verify(ack).acknowledge();
    }

    @Test
    void consumer_onOrderCancelled_inventoryNotFound_doesNothing() throws Exception {
        UUID orderId = UUID.randomUUID();
        String sku = "SKU-MISSING";
        int qty = 2;

        // Real service returns early for non-existent SKU (no-op, idempotent)
        // So we just verify the service is called and ack happens
        OrderCancelled cancelledEvent = new OrderCancelled(orderId, sku, qty, "trace-123", "span-456");
        String payload = objectMapper.writeValueAsString(cancelledEvent);
        consumer.onOrderCancelled(payload, null, ack);

        verify(inventoryService).release(eq(sku), anyInt());
        verify(ack).acknowledge();
    }

    @Test
    void consumer_poisonPill_invalidJson_acknowledgesAndDoesNotRetry() throws Exception {
        String invalidPayload = "{ invalid json }";

        consumer.onOrderCreated(invalidPayload, null, ack);
        consumer.onOrderCancelled(invalidPayload, null, ack);

        // Should acknowledge to avoid infinite retry loop (dead-letter handling)
        verify(ack, times(2)).acknowledge();
        verify(inventoryService, never()).reserve(anyString(), anyInt());
        verify(inventoryService, never()).release(anyString(), anyInt());
    }

    @Test
    void consumer_transientError_doesNotAcknowledge() throws Exception {
        UUID orderId = UUID.randomUUID();
        String sku = "SKU-123";
        int qty = 5;
        String idempotencyKey = "key-3";

        // Simulate a transient error (e.g., DB connection failed)
        doThrow(new IllegalStateException("DB connection failed"))
                .when(inventoryService).reserve(eq(sku), eq(qty));

        OrderCreated event = new OrderCreated(orderId, idempotencyKey, new BigDecimal("100.00"), "CREATED", sku, qty, "trace-123", "span-456");
        String payload = objectMapper.writeValueAsString(event);

        // The consumer should re-throw (not acknowledge) for transient errors
        try {
            consumer.onOrderCreated(payload, null, ack);
        } catch (RuntimeException ex) {
            assertThat(ex.getMessage()).contains("Failed to process event from orders.created");
        }

        // Should NOT acknowledge for transient errors (will retry)
        verify(ack, never()).acknowledge();
        verify(inventoryService).reserve(sku, qty);
    }
}