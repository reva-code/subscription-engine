package com.jio.productinventory.integration;
// SUPERSEDED: this file is emptied in the fix pass; the 422 body test moved to ProductControllerTest.
// Kept as a comment-only file because the tool cannot delete files.

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jio.productinventory.dto.PauseProductRequestDto;
import com.jio.productinventory.entity.Product;
import com.jio.productinventory.entity.ProductStatusHistory;
import com.jio.productinventory.entity.ProductStatusType;
import com.jio.productinventory.repository.ProductRepository;
import com.jio.productinventory.repository.ProductStatusHistoryRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * End-to-end pause-limit tests (C2 422 body) on the H2 'test' profile.
 * The C11 concurrent-race test is NOT here: it needs a real database (PostgreSQL/MariaDB Testcontainers),
 * which cannot be resolved in this offline build. See the fix-pass report.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PauseLimitIntegrationTest {

    private static final String BASE = "/tmf-api/productInventoryManagement/v4";

    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper objectMapper;
    @Autowired ProductRepository productRepository;
    @Autowired ProductStatusHistoryRepository productStatusHistoryRepository;

    // ── Helpers ───────────────────────────────────────────────

    private String seedActiveProduct() {
        Product product = Product.builder()
                .id(UUID.randomUUID().toString())
                .name("Pause Limit Product")
                .status(ProductStatusType.active)
                .isBundle(false)
                .isCustomerVisible(true)
                .atType("Product")
                .atBaseType("Product")
                .createdAt(OffsetDateTime.now())
                .updatedAt(OffsetDateTime.now())
                .build();
        productRepository.save(product);
        return product.getId();
    }

    private void seedSuspendedHistory(String productId, OffsetDateTime changedAt) {
        Product product = productRepository.findById(productId).orElseThrow();
        productStatusHistoryRepository.save(ProductStatusHistory.builder()
                .product(product)
                .fromStatus("active")
                .toStatus("suspended")
                .reason("earlier pause")
                .changedAt(changedAt)
                .build());
    }

    private String pauseBody() throws Exception {
        return objectMapper.writeValueAsString(PauseProductRequestDto.builder()
                .resumeDate(LocalDate.now().plusDays(10))
                .reason("travel")
                .build());
    }
}
