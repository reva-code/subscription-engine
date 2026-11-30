package com.jio.productinventory.integration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jio.productinventory.client.CommunicationClient;
import com.jio.productinventory.dto.PauseProductRequestDto;
import com.jio.productinventory.entity.*;
import com.jio.productinventory.events.ProductEventPublisher;
import com.jio.productinventory.repository.ProductRepository;
import com.jio.productinventory.repository.ProductStatusHistoryRepository;
import com.jio.productinventory.service.ProductService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.auditing.AuditingHandler;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * Two simultaneous pause requests against a real database, one pause below the limit.
 * Uses its own H2 database; NON_KEYWORDS=VALUE lets the tables with a "value" column be created.
 */
@SpringBootTest(properties = "spring.datasource.url="
        + "jdbc:h2:mem:pauseconcurrency;DB_CLOSE_DELAY=-1;MODE=MySQL;NON_KEYWORDS=VALUE")
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ProductPauseConcurrencyTest {

    private static final String BASE = "/tmf-api/productInventoryManagement/v4";

    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper objectMapper;
    @Autowired ProductRepository productRepository;
    @Autowired ProductStatusHistoryRepository productStatusHistoryRepository;
    @MockBean CommunicationClient communicationClient;
    @MockBean ProductEventPublisher eventPublisher;

    @Autowired AuditingHandler auditingHandler;

    /**
     * Existing defect, worked around for this test only: the default auditing clock supplies
     * LocalDateTime, which cannot be written to Product's OffsetDateTime audit fields.
     */
    @BeforeEach
    void supplyOffsetDateTimeToAuditing() {
        auditingHandler.setDateTimeProvider(() -> Optional.of(OffsetDateTime.now()));
    }

    @Test
    void simultaneousPausesAtCountOne_oneAcceptedOneRejected() throws Exception {
        String id = UUID.randomUUID().toString();
        Product product = productRepository.save(Product.builder()
                .id(id)
                .name("Jio Plan")
                .status(ProductStatusType.active)
                .isBundle(false)
                .isCustomerVisible(true)
                .atType("Product")
                .atBaseType("Product")
                .createdAt(OffsetDateTime.now())
                .updatedAt(OffsetDateTime.now())
                .build());
        productStatusHistoryRepository.save(ProductStatusHistory.builder()
                .product(product)
                .fromStatus("active")
                .toStatus("suspended")
                .reason("earlier pause")
                .changedAt(OffsetDateTime.now().minusMonths(1))
                .build());

        String body = objectMapper.writeValueAsString(PauseProductRequestDto.builder()
                .resumeDate(LocalDate.now().plusDays(10))
                .reason("travel")
                .build());
        CountDownLatch start = new CountDownLatch(1);
        Queue<String> errors = new ConcurrentLinkedQueue<>();
        Callable<Integer> pause = () -> {
            start.await();
            var result = mockMvc.perform(post(BASE + "/product/" + id + "/pause")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andReturn();
            if (result.getResolvedException() != null) {
                errors.add(result.getResolvedException().toString());
            }
            return result.getResponse().getStatus();
        };

        ExecutorService executor = Executors.newFixedThreadPool(2);
        List<Integer> statuses = new ArrayList<>();
        try {
            Future<Integer> first = executor.submit(pause);
            Future<Integer> second = executor.submit(pause);
            start.countDown();
            statuses.add(first.get(30, TimeUnit.SECONDS));
            statuses.add(second.get(30, TimeUnit.SECONDS));
        } finally {
            executor.shutdownNow();
        }

        assertThat(statuses).as("handler exceptions: %s", errors).containsExactlyInAnyOrder(200, 422);
        assertThat(productStatusHistoryRepository.countPausesInWindow(id,
                ProductService.PATCH_STATUS_REASON,
                OffsetDateTime.now().minusMonths(12), OffsetDateTime.now()))
                .isEqualTo(2);
    }
}
