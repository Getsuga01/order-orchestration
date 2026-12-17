package com.portfolio.inventory.domain;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * JPA repository for {@link Inventory}.
 */
@Repository
public interface InventoryRepository extends JpaRepository<Inventory, String> {

    /**
     * Atomically reserves quantity for a SKU. Returns the number of rows updated (1 if
     * successful, 0 if insufficient stock or SKU not found).
     */
    @Modifying
    @Transactional
    @Query("""
        UPDATE Inventory i
        SET i.available = i.available - :quantity,
            i.reserved = i.reserved + :quantity,
            i.version = i.version + 1
        WHERE i.sku = :sku AND i.available >= :quantity
        """)
    int reserve(String sku, int quantity);

    /**
     * Atomically releases quantity for a SKU. Returns the number of rows updated (1 if
     * successful, 0 if insufficient reserved stock or SKU not found).
     */
    @Modifying
    @Transactional
    @Query("""
        UPDATE Inventory i
        SET i.reserved = i.reserved - :quantity,
            i.available = i.available + :quantity,
            i.version = i.version + 1
        WHERE i.sku = :sku AND i.reserved >= :quantity
        """)
    int release(String sku, int quantity);

    /**
     * Returns the reserved quantity for a SKU, or 0 if not found.
     */
    @Query("SELECT COALESCE(i.reserved, 0) FROM Inventory i WHERE i.sku = :sku")
    int reservedFor(String sku);

    /**
     * Returns the available quantity for a SKU, or 0 if not found.
     */
    @Query("SELECT COALESCE(i.available, 0) FROM Inventory i WHERE i.sku = :sku")
    int availableFor(String sku);
}