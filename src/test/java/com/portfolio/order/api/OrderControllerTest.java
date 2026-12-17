package com.portfolio.order.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.portfolio.order.domain.Order;
import com.portfolio.order.domain.OrderRepository;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Integration test for {@code POST /orders}.
 *
 * <p>Verifies that submitting the same idempotency key twice creates exactly one order and
 * returns the same order id on both requests (idempotent replay).
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@Testcontainers
class OrderControllerTest {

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
    private TestRestTemplate rest;

    @Autowired
    private OrderRepository orderRepository;

    @Test
    void createOrder_isIdempotentByKey() {
        String key = "key-1";
        BigDecimal total = new BigDecimal("100.00");

        ResponseEntity<OrderResponse> first = postOrder(key, total, "SKU-001", 2);
        ResponseEntity<OrderResponse> second = postOrder(key, total, "SKU-001", 2);

        assertEquals(HttpStatus.CREATED, first.getStatusCode());
        assertEquals(HttpStatus.CREATED, second.getStatusCode());
        assertThat(first.getBody().getId()).isEqualTo(second.getBody().getId());
        assertThat(orderRepository.count()).isEqualTo(1);
    }

    private ResponseEntity<OrderResponse> postOrder(String idempotencyKey, BigDecimal total, String sku, int quantity) {
        HttpHeaders headers = new HttpHeaders();
        headers.set("idempotency-key", idempotencyKey);
        OrderRequest request = new OrderRequest();
        request.setTotal(total);
        request.setSku(sku);
        request.setQuantity(quantity);
        HttpEntity<OrderRequest> entity = new HttpEntity<>(request, headers);
        return rest.postForEntity("/orders", entity, OrderResponse.class);
    }
}