package com.portfolio.order.api;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Response body for {@code POST /orders} and idempotent replays.
 */
public class OrderResponse {

    private UUID id;
    private String status;
    private BigDecimal total;
    private Instant createdAt;

    public UUID getId() {
        return id;
    }

    public void setId(UUID id) {
        this.id = id;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public BigDecimal getTotal() {
        return total;
    }

    public void setTotal(BigDecimal total) {
        this.total = total;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }
}
