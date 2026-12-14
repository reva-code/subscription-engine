package com.jio.productinventory.repository;

import com.jio.productinventory.entity.Product;
import com.jio.productinventory.entity.ProductStatusType;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface ProductRepository extends JpaRepository<Product, String>, JpaSpecificationExecutor<Product> {

    // Single-product fetch. Hibernate cannot JOIN FETCH more than one List ("bag") in one query
    // (MultipleBagFetchException), so only relatedParty is fetched here; the other collections load
    // lazily inside the calling service transaction.
    @Query("""
        SELECT p FROM Product p
        LEFT JOIN FETCH p.relatedParty
        WHERE p.id = :id
        """)
    Optional<Product> findByIdWithCollections(@Param("id") String id);

    // Customer-centric: all products owned by a party
    @Query("""
        SELECT DISTINCT p FROM Product p
        JOIN p.relatedParty rp
        WHERE rp.partyId = :partyId AND rp.role = :role
        """)
    Page<Product> findByRelatedPartyIdAndRole(
            @Param("partyId") String partyId,
            @Param("role") String role,
            Pageable pageable);

    // Find by billing account (TMF666 Account Management link)
    Page<Product> findByBillingAccountId(String billingAccountId, Pageable pageable);

    // Find by status
    Page<Product> findByStatus(ProductStatusType status, Pageable pageable);

    // Find by product offering (TMF620 catalog link)
    Page<Product> findByProductOfferingId(String productOfferingId, Pageable pageable);

    // Reverse lookup: products created from a specific order
    @Query("""
        SELECT DISTINCT p FROM Product p
        JOIN p.productOrderItem oi
        WHERE oi.productOrderId = :orderId
        """)
    Page<Product> findByOrderId(@Param("orderId") String orderId, Pageable pageable);

    // Count by status (for metrics/reporting)
    long countByStatus(ProductStatusType status);

    // Existence check for product offering validation
    boolean existsByProductOfferingId(String productOfferingId);

    // Row lock serializing pause requests for one product (held until the transaction ends)
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM Product p WHERE p.id = :id")
    Optional<Product> lockById(@Param("id") String id);

    // Current status read straight from the database (not from the persistence context)
    @Query("SELECT p.status FROM Product p WHERE p.id = :id")
    Optional<ProductStatusType> findStatusById(@Param("id") String id);
}
