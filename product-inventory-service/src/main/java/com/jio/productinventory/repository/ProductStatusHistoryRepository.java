package com.jio.productinventory.repository;

import com.jio.productinventory.entity.ProductStatusHistory;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.List;

@Repository
public interface ProductStatusHistoryRepository extends JpaRepository<ProductStatusHistory, Long> {

    // Chronological status transitions for a given product
    List<ProductStatusHistory> findByProductIdOrderByChangedAtAsc(String productId);

    // Counted pauses of one product in (windowStart, windowEnd]. Excludes suspended rows
    // written on creation (no fromStatus) or by PATCH (patchReason).
    @Query("""
        SELECT COUNT(h) FROM ProductStatusHistory h
        WHERE h.product.id = :productId
          AND h.toStatus = 'suspended'
          AND h.fromStatus IS NOT NULL
          AND (h.reason IS NULL OR h.reason <> :patchReason)
          AND h.changedAt > :windowStart
          AND h.changedAt <= :windowEnd
        """)
    long countPausesInWindow(
            @Param("productId") String productId,
            @Param("patchReason") String patchReason,
            @Param("windowStart") OffsetDateTime windowStart,
            @Param("windowEnd") OffsetDateTime windowEnd);
}
