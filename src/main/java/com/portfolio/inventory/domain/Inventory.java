package com.portfolio.inventory.domain;

import java.util.Objects;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

/**
 * Inventory aggregate root representing stock levels for a SKU.
 *
 * <p>PostgreSQL is the single source of truth for inventory state. Kafka is used only
 * for consuming events (OrderCreated, OrderCancelled) that mutate inventory, never for
 * storing state.
 */
@Entity
@Table(name = "inventory")
public class Inventory {

    @Id
    @Column(name = "sku", nullable = false, length = 100)
    private String sku;

    @Column(name = "available", nullable = false)
    private int available;

    @Column(name = "reserved", nullable = false)
    private int reserved;

    @Version
    private Long version;

    protected Inventory() {
    }

    public Inventory(String sku, int available, int reserved) {
        this.sku = sku;
        this.available = available;
        this.reserved = reserved;
    }

    public String getSku() {
        return sku;
    }

    public void setSku(String sku) {
        this.sku = sku;
    }

    public int getAvailable() {
        return available;
    }

    public void setAvailable(int available) {
        this.available = available;
    }

    public int getReserved() {
        return reserved;
    }

    public void setReserved(int reserved) {
        this.reserved = reserved;
    }

    public Long getVersion() {
        return version;
    }

    public void setVersion(Long version) {
        this.version = version;
    }

    /**
     * Reserves the given quantity from available stock.
     *
     * @throws IllegalStateException if insufficient available stock
     */
    public void reserve(int quantity) {
        if (quantity < 0) {
            throw new IllegalArgumentException("Quantity must be non-negative");
        }
        if (available < quantity) {
            throw new IllegalStateException("Insufficient stock for SKU " + sku + ": available=" + available + ", requested=" + quantity);
        }
        this.available -= quantity;
        this.reserved += quantity;
    }

    /**
     * Releases the given quantity back to available stock.
     *
     * @throws IllegalStateException if insufficient reserved stock to release
     */
    public void release(int quantity) {
        if (quantity < 0) {
            throw new IllegalArgumentException("Quantity must be non-negative");
        }
        if (reserved < quantity) {
            throw new IllegalStateException("Cannot release more than reserved for SKU " + sku + ": reserved=" + reserved + ", requested=" + quantity);
        }
        this.reserved -= quantity;
        this.available += quantity;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof Inventory inventory)) {
            return false;
        }
        return Objects.equals(sku, inventory.sku);
    }

    @Override
    public int hashCode() {
        return Objects.hashCode(sku);
    }

    @Override
    public String toString() {
        return "Inventory{sku='" + sku + "', available=" + available + ", reserved=" + reserved + '}';
    }
}