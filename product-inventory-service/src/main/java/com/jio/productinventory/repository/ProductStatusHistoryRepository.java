package com.jio.productinventory.repository;

import com.jio.productinventory.entity.ProductStatusHistory;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface ProductStatusHistoryRepository extends JpaRepository<ProductStatusHistory, Long> {

    // Chronological status transitions for a given product
    List<ProductStatusHistory> findByProductIdOrderByChangedAtAsc(String productId);

    // Latest transition INTO suspended from a non-suspended status (pause start).
    // Suspended-to-suspended extension rows are excluded so they do not move the pause start.
    @Query("SELECT h FROM ProductStatusHistory h " +
           "WHERE h.product.id = :productId " +
           "AND h.toStatus = 'suspended' " +
           "AND (h.fromStatus IS NULL OR h.fromStatus <> 'suspended') " +
           "ORDER BY h.changedAt DESC")
    List<ProductStatusHistory> findPauseStartRows(@Param("productId") String productId);

    default Optional<ProductStatusHistory> findPauseStart(String productId) {
        return findPauseStartRows(productId).stream().findFirst();
    }
}
