package com.portfolio.order.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.dao.DataIntegrityViolationException;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Integration test for {@link OrderRepository}.
 *
 * <p>Verifies persistence of an order and the uniqueness of the idempotency key.
 */
@DataJpaTest
@Testcontainers
class OrderRepositoryTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:15-alpine")
        .withDatabaseName("orders")
        .withUsername("orders_app")
        .withPassword("orders_pass");

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired
    private OrderRepository orderRepository;

    @Test
    void saveAndFindByIdempotencyKey() {
        Order order = new Order(UUID.randomUUID(), "key-1", new BigDecimal("100.00"), "SKU-001", 2);
        orderRepository.saveAndFlush(order);

        Order found = orderRepository.findByIdempotencyKey("key-1").orElseThrow();
        assertThat(found.getId()).isEqualTo(order.getId());
        assertThat(found.getStatus()).isEqualTo(Order.Status.CREATED);
        assertThat(found.getTotal()).isEqualByComparingTo("100.00");
        assertThat(found.getSku()).isEqualTo("SKU-001");
        assertThat(found.getQuantity()).isEqualTo(2);
    }

    @Test
    void idempotencyKeyIsUnique() {
        orderRepository.saveAndFlush(new Order(UUID.randomUUID(), "key-1", new BigDecimal("100.00"), "SKU-001", 2));

        assertThrows(DataIntegrityViolationException.class, () ->
                orderRepository.saveAndFlush(new Order(UUID.randomUUID(), "key-1", new BigDecimal("200.00"), "SKU-002", 3)));
    }
}