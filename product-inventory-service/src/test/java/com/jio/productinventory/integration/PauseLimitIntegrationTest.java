package com.jio.productinventory.integration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jio.productinventory.dto.PauseProductRequestDto;
import com.jio.productinventory.entity.Product;
import com.jio.productinventory.entity.ProductStatusHistory;
import com.jio.productinventory.entity.ProductStatusType;
import com.jio.productinventory.repository.ProductRepository;
import com.jio.productinventory.repository.ProductStatusHistoryRepository;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * End-to-end pause tests on the H2 'test' profile (H2 takes the PESSIMISTIC_WRITE row lock, SELECT ... FOR UPDATE).
 * C11: two simultaneous pause requests for one product; the row lock lets exactly one through.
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

    // ── C11: concurrent pause requests ────────────────────────

    @RepeatedTest(5)
    void twoSimultaneousPausesOnlyOneSucceeds() throws Exception {
        String id = seedActiveProduct();
        String body = pauseBody();
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Callable<MvcResult> pause = () -> {
                ready.countDown();
                go.await();
                return mockMvc.perform(post(BASE + "/product/" + id + "/pause")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body))
                        .andReturn();
            };
            List<Future<MvcResult>> futures = new ArrayList<>();
            futures.add(pool.submit(pause));
            futures.add(pool.submit(pause));
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            go.countDown();

            List<Integer> statuses = new ArrayList<>();
            String rejected = null;
            for (Future<MvcResult> f : futures) {
                MvcResult r = f.get(30, TimeUnit.SECONDS);
                statuses.add(r.getResponse().getStatus());
                if (r.getResponse().getStatus() == 422) {
                    rejected = r.getResponse().getContentAsString();
                }
            }

            assertThat(statuses).containsExactlyInAnyOrder(200, 422);
            assertThat(rejected).contains("Invalid Status Transition");
            assertThat(productRepository.findById(id).orElseThrow().getStatus()).isEqualTo(ProductStatusType.suspended);
            assertThat(productStatusHistoryRepository.findByProductIdOrderByChangedAtAsc(id))
                    .filteredOn(h -> "suspended".equals(h.getToStatus()))
                    .hasSize(1);
        } finally {
            pool.shutdownNow();
        }
    }
}
