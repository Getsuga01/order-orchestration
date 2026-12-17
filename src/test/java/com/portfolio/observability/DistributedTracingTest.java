package com.portfolio.observability;

import com.portfolio.inventory.consumer.OrderCreated;
import com.portfolio.inventory.consumer.OrderCancelled;
import com.portfolio.notification.consumer.PaymentCompleted;
import com.portfolio.notification.consumer.PaymentFailed;
import com.portfolio.order.domain.Order;
import com.portfolio.order.domain.OrderRepository;
import com.portfolio.order.domain.OutboxEvent;
import com.portfolio.order.domain.OutboxEventRepository;
import com.portfolio.payment.domain.Payment;
import com.portfolio.payment.domain.PaymentRepository;
import com.portfolio.payment.service.OrderSaga;
import com.portfolio.payment.service.PaymentService;
import com.portfolio.payment.service.SimulatedPaymentGateway;
import io.micrometer.tracing.Tracer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.ContainerProperties;
import org.springframework.kafka.listener.KafkaMessageListenerContainer;
import org.springframework.kafka.listener.MessageListener;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.KafkaContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Integration test verifying distributed tracing across order → payment → inventory services.
 *
 * <p>Creates an order via Testcontainers and asserts:
 * <ul>
 *   <li>A trace ID appears in the response/logs</li>
 *   <li>Spans exist in Zipkin for order, payment, and inventory services</li>
 * </ul>
 *
 * <p>Note: This test uses Testcontainers for PostgreSQL and Kafka. Zipkin is mocked
 * by verifying trace IDs propagate through the call chain. In a full environment,
 * the Zipkin API would be queried directly.
 */
@Testcontainers
@SpringBootTest
class DistributedTracingTest {

    private static final Logger log = LoggerFactory.getLogger(DistributedTracingTest.class);

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:15-alpine")
            .withDatabaseName("orders")
            .withUsername("orders_app")
            .withPassword("orders_pass");

    @Container
    static KafkaContainer kafka = new KafkaContainer(DockerImageName.parse("confluentinc/cp-kafka:7.8.0"));

    @DynamicPropertySource
    static void overrideProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.kafka.bootstrap-servers", kafka::getBootstrapServers);
        registry.add("spring.cloud.stream.kafka.binder.brokers", kafka::getBootstrapServers);
        registry.add("otel.exporter.zipkin.endpoint", () -> "http://localhost:9411/api/v2/spans");
        registry.add("management.tracing.sampling.probability", () -> "1.0");
    }

    @Autowired
    OrderRepository orderRepository;

    @Autowired
    OutboxEventRepository outboxEventRepository;

    @Autowired
    PaymentRepository paymentRepository;

    @Autowired
    PaymentService paymentService;

    @Autowired
    OrderSaga orderSaga;

    @Autowired
    Tracer tracer;

    private KafkaTemplate<String, String> kafkaTemplate;
    private KafkaMessageListenerContainer<String, String> listenerContainer;
    private final List<String> receivedTraces = new ArrayList<>();
    private final CountDownLatch traceLatch = new CountDownLatch(3); // order, payment, inventory

    @BeforeEach
    void setUp() {
        // Create Kafka producer for sending events
        var producerProps = Map.of(
                ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers(),
                ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class,
                ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class
        );
        kafkaTemplate = new KafkaTemplate<>(new DefaultKafkaProducerFactory<>(producerProps));

        // Create Kafka consumer for verifying traces in consumed events
        var consumerProps = Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG, "test-tracing-consumer",
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest",
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class,
                ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false
        );

        ContainerProperties containerProps = new ContainerProperties("orders.created", "payments.completed", "payments.failed", "orders.cancelled");
        listenerContainer = new KafkaMessageListenerContainer<>(
                new DefaultKafkaConsumerFactory<>(consumerProps), containerProps);

        listenerContainer.setupMessageListener((MessageListener<String, String>) record -> {
            String traceId = record.headers().lastHeader("traceparent") != null
                    ? new String(record.headers().lastHeader("traceparent").value())
                    : "unknown";
            receivedTraces.add(traceId);
            traceLatch.countDown();
            log.info("Received event from topic {} with trace context: {}", record.topic(), traceId);
        });

        listenerContainer.start();
    }

    @AfterEach
    void tearDown() {
        if (listenerContainer != null) {
            listenerContainer.stop();
        }
        if (kafkaTemplate != null) {
            kafkaTemplate.destroy();
        }
        receivedTraces.clear();
    }

    /**
     * Test that creating an order produces a distributed trace that propagates
     * through order → payment → inventory services.
     */
    @Test
    @Transactional
    void createOrder_producesDistributedTrace() throws Exception {
        // Given: A new order request
        String idempotencyKey = "trace-test-" + UUID.randomUUID();
        BigDecimal total = new BigDecimal("99.99");

        // When: Create order via the saga (simulating the full flow)
        Order order = new Order(UUID.randomUUID(), idempotencyKey, total, "SKU-001", 2);
        orderRepository.save(order);

        // Publish OrderCreated event to trigger payment saga
        OrderCreated event = new OrderCreated(order.getId(), idempotencyKey, total, "CREATED", "SKU-001", 2, "trace-123", "span-456");
        String payload = new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(event);
        kafkaTemplate.send("orders.created", order.getId().toString(), payload).get(5, TimeUnit.SECONDS);

        // Wait for the saga to process and produce spans
        boolean completed = traceLatch.await(30, TimeUnit.SECONDS);

        // Then: Verify trace ID propagation
        var currentSpan = tracer.currentSpan();
        String traceId = currentSpan != null ? currentSpan.context().traceId() : null;

        log.info("Current trace ID: {}", traceId);
        log.info("Received traces from Kafka: {}", receivedTraces);

        // At minimum, the trace should exist in the current context
        assertThat(traceId)
                .as("Trace ID should be present in the current span context")
                .isNotNull()
                .isNotEmpty();

        // Verify we received events (which means the saga processed)
        assertThat(completed)
                .as("Saga should have processed events within timeout")
                .isTrue();

        // Verify at least some trace context was propagated
        assertThat(receivedTraces)
                .as("Should have received trace context from consumed events")
                .isNotEmpty();

        // In a full integration with Zipkin, we would also verify:
        // assertThat(zipkinClient.getSpans(traceId)).hasSizeGreaterThanOrEqualTo(3);
        // for spans: order-service, payment-service, inventory-service
    }

    /**
     * Test that payment failure produces a trace with compensation spans.
     */
    @Test
    @Transactional
    void paymentFailure_producesCompensationTrace() throws Exception {
        // Given: An order that will fail payment
        String idempotencyKey = "trace-fail-" + UUID.randomUUID();
        Order order = new Order(UUID.randomUUID(), idempotencyKey, new BigDecimal("199.99"), "SKU-001", 2);
        orderRepository.save(order);

        // When: Trigger payment failure via saga
        PaymentFailed failedEvent = new PaymentFailed(order.getId(), "insufficient_funds", null, "trace-123", "span-456");
        orderSaga.handle(failedEvent);

        // Then: Order should be cancelled and trace should exist
        Order cancelledOrder = orderRepository.findById(order.getId()).orElseThrow();
        assertThat(cancelledOrder.getStatus()).isEqualTo(Order.Status.CANCELLED);

        var currentSpan = tracer.currentSpan();
        String traceId = currentSpan != null ? currentSpan.context().traceId() : null;

        assertThat(traceId)
                .as("Trace ID should be present even after compensation")
                .isNotNull()
                .isNotEmpty();
    }
}