package com.jio.productinventory.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jio.productinventory.dto.*;
import com.jio.productinventory.exception.*;
import com.jio.productinventory.service.ProductService;
import org.junit.jupiter.api.Test;
import com.jio.productinventory.client.CommunicationClient;
import com.jio.productinventory.entity.Product;
import com.jio.productinventory.entity.ProductStatusHistory;
import com.jio.productinventory.entity.ProductStatusType;
import com.jio.productinventory.events.ProductEventPublisher;
import com.jio.productinventory.mapper.ProductMapper;
import com.jio.productinventory.repository.ProductRepository;
import com.jio.productinventory.repository.ProductStatusHistoryRepository;
import com.jio.productinventory.util.HrefBuilder;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.data.domain.*;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(ProductController.class)
class ProductControllerTest {

    private static final String BASE = "/tmf-api/productInventoryManagement/v4";

    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper objectMapper;
    @MockBean  ProductService productService;

    @Test
    void createProduct_returns201() throws Exception {
        ProductCreateDto request = ProductCreateDto.builder()
                .name("Jio Prime")
                .status("created")
                .build();

        ProductDto response = ProductDto.builder()
                .id("uuid-1")
                .name("Jio Prime")
                .status("created")
                .build();

        when(productService.createProduct(any())).thenReturn(response);

        mockMvc.perform(post(BASE + "/product")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value("uuid-1"))
                .andExpect(jsonPath("$.status").value("created"))
                .andExpect(header().exists("Location"));
    }

    @Test
    void getProduct_notFound_returns404() throws Exception {
        when(productService.getProduct(eq("missing"), any()))
                .thenThrow(new ProductNotFoundException("missing"));

        mockMvc.perform(get(BASE + "/product/missing"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("404"));
    }

    @Test
    void listProducts_returnsPaginationHeaders() throws Exception {
        ProductDto dto = ProductDto.builder().id("id-1").status("active").build();
        Page<ProductDto> page = new PageImpl<>(List.of(dto), PageRequest.of(0, 20), 1);

        when(productService.listProducts(any(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), anyInt(), anyInt(), any()))
                .thenReturn(page);

        mockMvc.perform(get(BASE + "/product").param("limit", "20").param("offset", "0"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Total-Count", "1"))
                .andExpect(header().string("X-Result-Count", "1"))
                .andExpect(jsonPath("$[0].id").value("id-1"));
    }

    @Test
    void patchProduct_invalidTransition_returns422() throws Exception {
        ProductUpdateDto dto = ProductUpdateDto.builder().status("active").build();

        when(productService.patchProduct(eq("id-1"), any()))
                .thenThrow(new InvalidStatusTransitionException("Transition not permitted"));

        mockMvc.perform(patch(BASE + "/product/id-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(dto)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("422"));
    }

    @Test
    void deleteProduct_returns204() throws Exception {
        doNothing().when(productService).deleteProduct("id-1");

        mockMvc.perform(delete(BASE + "/product/id-1"))
                .andExpect(status().isNoContent());
    }

    @Test
    void getStatusHistory_returns200WithDtoList() throws Exception {
        OffsetDateTime changedAt = OffsetDateTime.parse("2024-01-01T00:00:00Z");
        ProductStatusHistoryDto history = ProductStatusHistoryDto.builder()
                .fromStatus(null)
                .toStatus("created")
                .reason("Product created")
                .changedAt(changedAt)
                .build();

        when(productService.getStatusHistory("id-1", "cust-001")).thenReturn(List.of(history));

        mockMvc.perform(get(BASE + "/product/id-1/statusHistory").param("customerId", "cust-001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].toStatus").value("created"))
                .andExpect(jsonPath("$[0].reason").value("Product created"));
    }

    @Test
    void getStatusHistory_notFound_returns404() throws Exception {
        when(productService.getStatusHistory("missing", "cust-001"))
                .thenThrow(new ProductNotFoundException("missing"));

        mockMvc.perform(get(BASE + "/product/missing/statusHistory").param("customerId", "cust-001"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("404"));
    }

    @Test
    void getStatusHistory_notOwner_returns404() throws Exception {
        when(productService.getStatusHistory("id-1", "cust-other"))
                .thenThrow(new ProductNotFoundException("id-1"));

        mockMvc.perform(get(BASE + "/product/id-1/statusHistory").param("customerId", "cust-other"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("404"));
    }

    @Test
    void createProduct_missingStatus_returns400() throws Exception {
        ProductCreateDto request = ProductCreateDto.builder()
                .name("Jio Prime")
                // status intentionally omitted
                .build();

        mockMvc.perform(post(BASE + "/product")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest());
    }

    // ── PATCH /product/{id}/pause ─────────────────────────────

    private static final String PAUSE_PATH = BASE + "/product/id-1/pause";

    @Test
    void extendPause_validDate_returns200AndPassesResumeDateToService() throws Exception {
        ProductDto response = ProductDto.builder().id("id-1").status("suspended").build();
        when(productService.extendPause(eq("id-1"), any())).thenReturn(response);

        mockMvc.perform(patch(PAUSE_PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"resumeDate\":\"2026-12-10\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("id-1"))
                .andExpect(jsonPath("$.status").value("suspended"));

        ArgumentCaptor<ExtendPauseRequestDto> captor = ArgumentCaptor.forClass(ExtendPauseRequestDto.class);
        verify(productService).extendPause(eq("id-1"), captor.capture());
        org.assertj.core.api.Assertions.assertThat(captor.getValue().getResumeDate()).isEqualTo("2026-12-10");
    }

    @Test
    void extendPause_missingOrBlankResumeDate_returns400RequiredNoChange() throws Exception {
        when(productService.extendPause(eq("id-1"), any()))
                .thenThrow(new IllegalArgumentException("RESUME_DATE_REQUIRED: resumeDate is required (yyyy-MM-dd)."));

        mockMvc.perform(patch(PAUSE_PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("400"))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("RESUME_DATE_REQUIRED")));
    }

    @Test
    void extendPause_todayOrPast_returns400NotInFuture() throws Exception {
        when(productService.extendPause(eq("id-1"), any()))
                .thenThrow(new IllegalArgumentException("RESUME_DATE_NOT_IN_FUTURE: resumeDate must be after today."));

        mockMvc.perform(patch(PAUSE_PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"resumeDate\":\"2020-01-01\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("400"))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("RESUME_DATE_NOT_IN_FUTURE")));
    }

    @Test
    void extendPause_beyondCap_returns400BeyondCap() throws Exception {
        when(productService.extendPause(eq("id-1"), any()))
                .thenThrow(new IllegalArgumentException("RESUME_DATE_BEYOND_CAP: resumeDate must be on or before 2026-12-31."));

        mockMvc.perform(patch(PAUSE_PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"resumeDate\":\"2099-01-01\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("400"))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("RESUME_DATE_BEYOND_CAP")));
    }

    @Test
    void extendPause_notSuspended_returns422() throws Exception {
        when(productService.extendPause(eq("id-1"), any()))
                .thenThrow(new InvalidStatusTransitionException("Invalid Status Transition: product is not suspended"));

        mockMvc.perform(patch(PAUSE_PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"resumeDate\":\"2026-12-10\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("422"));
    }

    @Test
    void extendPause_noPauseStart_returns422NoPauseStart() throws Exception {
        when(productService.extendPause(eq("id-1"), any()))
                .thenThrow(new InvalidStatusTransitionException("RESUME_DATE_NO_PAUSE_START: no pause start found in status history"));

        mockMvc.perform(patch(PAUSE_PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"resumeDate\":\"2026-12-10\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("422"))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("RESUME_DATE_NO_PAUSE_START")));
    }

    @Test
    void extendPause_unknownId_returns404() throws Exception {
        when(productService.extendPause(eq("missing"), any()))
                .thenThrow(new ProductNotFoundException("missing"));

        mockMvc.perform(patch(BASE + "/product/missing/pause")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"resumeDate\":\"2026-12-10\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("404"));
    }

    @Test
    void extendPause_doesNotUsePostOrPatchOnProductRoot() throws Exception {
        // PATCH on /product/{id} keeps its own handler; the pause extension must not reach it.
        mockMvc.perform(patch(BASE + "/product/id-1/pause")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"resumeDate\":\"2026-12-10\"}"));
        verify(productService, never()).patchProduct(any(), any());
    }

    // ── PATCH /product/{id}/pause through the REAL ProductService (repository mocked) ──

    private static final ZoneId KOLKATA = ZoneId.of("Asia/Kolkata");

    private static LocalDate kolkataToday() {
        return LocalDate.now(KOLKATA);
    }

    private static Product suspendedProductSince(LocalDate pauseStartDay) {
        Product product = Product.builder().status(ProductStatusType.suspended).build();
        product.setId("id-1");
        product.getStatusHistory().add(ProductStatusHistory.builder()
                .product(product)
                .fromStatus("active")
                .toStatus("suspended")
                .changedAt(pauseStartDay.atTime(12, 0).atZone(KOLKATA).toOffsetDateTime())
                .build());
        return product;
    }

    /** MockMvc wired to a real ProductService whose repository returns the given product for id-1. */
    private MockMvc realServiceMvc(ProductRepository repository) {
        ProductMapper mapper = mock(ProductMapper.class);
        when(mapper.toDto(any(Product.class))).thenReturn(ProductDto.builder().id("id-1").status("suspended").build());
        ProductService realService = new ProductService(repository, mock(ProductStatusHistoryRepository.class),
                mapper, mock(ProductEventPublisher.class), mock(HrefBuilder.class), mock(CommunicationClient.class));
        ReflectionTestUtils.setField(realService, "pauseMinDays", 1);
        ReflectionTestUtils.setField(realService, "pauseMaxDays", 90);
        return MockMvcBuilders.standaloneSetup(new ProductController(realService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    private ProductRepository repositoryReturning(Product product) {
        ProductRepository repository = mock(ProductRepository.class);
        when(repository.findByIdWithCollections("id-1")).thenReturn(Optional.of(product));
        when(repository.save(any(Product.class))).thenAnswer(inv -> inv.getArgument(0));
        return repository;
    }

    private org.springframework.test.web.servlet.ResultActions patchPause(MockMvc mvc, String id, LocalDate date) throws Exception {
        return mvc.perform(patch(BASE + "/product/" + id + "/pause")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"resumeDate\":\"" + date + "\"}"));
    }

    @Test
    void api_pauseStartPlus90_returns200AndAppendsOneRow() throws Exception {
        LocalDate start = kolkataToday().minusDays(10);
        Product product = suspendedProductSince(start);
        int historyBefore = product.getStatusHistory().size();
        ProductRepository repository = repositoryReturning(product);

        patchPause(realServiceMvc(repository), "id-1", start.plusDays(90))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("id-1"));

        org.assertj.core.api.Assertions.assertThat(product.getResumeDate()).isEqualTo(start.plusDays(90));
        org.assertj.core.api.Assertions.assertThat(product.getStatusHistory()).hasSize(historyBefore + 1);
        verify(repository).save(product);
    }

    @Test
    void api_tomorrow_returns200() throws Exception {
        Product product = suspendedProductSince(kolkataToday().minusDays(10));
        ProductRepository repository = repositoryReturning(product);

        patchPause(realServiceMvc(repository), "id-1", kolkataToday().plusDays(1))
                .andExpect(status().isOk());
        verify(repository).save(product);
    }

    @Test
    void api_today_returns400NotInFuture_noChange() throws Exception {
        Product product = suspendedProductSince(kolkataToday().minusDays(10));
        int historyBefore = product.getStatusHistory().size();
        ProductRepository repository = repositoryReturning(product);

        patchPause(realServiceMvc(repository), "id-1", kolkataToday())
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("400"))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("RESUME_DATE_NOT_IN_FUTURE")));

        org.assertj.core.api.Assertions.assertThat(product.getResumeDate()).isNull();
        org.assertj.core.api.Assertions.assertThat(product.getStatusHistory()).hasSize(historyBefore);
        verify(repository, never()).save(any());
    }

    @Test
    void api_pauseStartPlus91_returns400BeyondCap_noChange() throws Exception {
        LocalDate start = kolkataToday().minusDays(10);
        Product product = suspendedProductSince(start);
        int historyBefore = product.getStatusHistory().size();
        ProductRepository repository = repositoryReturning(product);

        patchPause(realServiceMvc(repository), "id-1", start.plusDays(91))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("400"))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("RESUME_DATE_BEYOND_CAP")));

        org.assertj.core.api.Assertions.assertThat(product.getResumeDate()).isNull();
        org.assertj.core.api.Assertions.assertThat(product.getStatusHistory()).hasSize(historyBefore);
        verify(repository, never()).save(any());
    }

    @Test
    void api_missingResumeDate_returns400Required_noChange() throws Exception {
        Product product = suspendedProductSince(kolkataToday().minusDays(10));
        ProductRepository repository = repositoryReturning(product);

        realServiceMvc(repository).perform(patch(PAUSE_PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("RESUME_DATE_REQUIRED")));

        org.assertj.core.api.Assertions.assertThat(product.getResumeDate()).isNull();
        verify(repository, never()).save(any());
    }

    @Test
    void api_notSuspended_returns422_noChange() throws Exception {
        Product product = Product.builder().status(ProductStatusType.active).build();
        product.setId("id-1");
        ProductRepository repository = repositoryReturning(product);

        patchPause(realServiceMvc(repository), "id-1", kolkataToday().minusDays(1))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("422"));

        org.assertj.core.api.Assertions.assertThat(product.getResumeDate()).isNull();
        verify(repository, never()).save(any());
    }

    @Test
    void api_suspendedWithoutIntoSuspendedRow_returns422NoPauseStart_noChange() throws Exception {
        Product product = Product.builder().status(ProductStatusType.suspended).build();
        product.setId("id-1");
        int historyBefore = product.getStatusHistory().size();
        ProductRepository repository = repositoryReturning(product);

        patchPause(realServiceMvc(repository), "id-1", kolkataToday().plusDays(5))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("422"))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("RESUME_DATE_NO_PAUSE_START")));

        org.assertj.core.api.Assertions.assertThat(product.getResumeDate()).isNull();
        org.assertj.core.api.Assertions.assertThat(product.getStatusHistory()).hasSize(historyBefore);
        verify(repository, never()).save(any());
    }

    @Test
    void api_unknownId_returns404_noChange() throws Exception {
        ProductRepository repository = mock(ProductRepository.class);
        when(repository.findByIdWithCollections("missing")).thenReturn(Optional.empty());

        patchPause(realServiceMvc(repository), "missing", kolkataToday().plusDays(5))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("404"));
        verify(repository, never()).save(any());
    }

    @Test
    void api_cumulativeCap_secondExtensionToStartPlus95_rejected_thenStartPlus90_accepted() throws Exception {
        LocalDate start = kolkataToday().minusDays(30);
        Product product = suspendedProductSince(start);
        product.setResumeDate(start.plusDays(80));
        product.getStatusHistory().add(ProductStatusHistory.builder()
                .product(product)
                .fromStatus("suspended")
                .toStatus("suspended")
                .changedAt(OffsetDateTime.now())
                .resumeDate(start.plusDays(80))
                .build());
        int historyBefore = product.getStatusHistory().size();
        ProductRepository repository = repositoryReturning(product);
        MockMvc mvc = realServiceMvc(repository);

        patchPause(mvc, "id-1", start.plusDays(95))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("RESUME_DATE_BEYOND_CAP")));
        org.assertj.core.api.Assertions.assertThat(product.getResumeDate()).isEqualTo(start.plusDays(80));
        org.assertj.core.api.Assertions.assertThat(product.getStatusHistory()).hasSize(historyBefore);
        verify(repository, never()).save(any());

        patchPause(mvc, "id-1", start.plusDays(90))
                .andExpect(status().isOk());
        org.assertj.core.api.Assertions.assertThat(product.getResumeDate()).isEqualTo(start.plusDays(90));
        verify(repository).save(product);
    }
}
