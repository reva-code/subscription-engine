package com.jio.productinventory.service;

import com.jio.productinventory.client.CommunicationClient;
import com.jio.productinventory.dto.*;
import com.jio.productinventory.entity.*;
import com.jio.productinventory.events.ProductEventPublisher;
import com.jio.productinventory.config.SubscriptionPauseProperties;
import com.jio.productinventory.exception.InvalidStatusTransitionException;
import com.jio.productinventory.exception.PauseLimitExceededException;
import com.jio.productinventory.exception.ProductNotFoundException;
import com.jio.productinventory.mapper.ProductMapper;
import com.jio.productinventory.repository.ProductRepository;
import com.jio.productinventory.util.HrefBuilder;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicInteger;
import com.jio.productinventory.repository.ProductStatusHistoryRepository;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ProductServiceTest {

    @Mock private ProductRepository productRepository;
    @Mock private ProductStatusHistoryRepository productStatusHistoryRepository;
    @Mock private ProductMapper mapper;
    @Mock private ProductEventPublisher eventPublisher;
    @Mock private HrefBuilder hrefBuilder;
    @Mock private CommunicationClient communicationClient;

    @InjectMocks
    private ProductService service;

    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-12-13T00:00:00Z"), ZoneOffset.UTC);

    /** Explicit construction so pause tests control the clock and the limit (@InjectMocks would pass null). */
    private ProductService newService(Clock clock, int maxPauses) {
        ProductService s = new ProductService(productRepository, productStatusHistoryRepository, mapper,
                eventPublisher, hrefBuilder, communicationClient, clock, new SubscriptionPauseProperties(maxPauses));
        ReflectionTestUtils.setField(s, "pauseMinDays", 1);
        ReflectionTestUtils.setField(s, "pauseMaxDays", 90);
        return s;
    }

    @BeforeEach
    void setPauseWindow() {
        service = newService(FIXED_CLOCK, 2);
    }

    @Test
    void createProduct_happyPath_returnsDto() {
        ProductCreateDto dto = ProductCreateDto.builder()
                .status("created")
                .name("Jio 5G Unlimited")
                .build();

        Product entity = Product.builder()
                .status(ProductStatusType.created)
                .name("Jio 5G Unlimited")
                .build();
        entity.setId("test-id");

        ProductDto expected = ProductDto.builder().id("test-id").name("Jio 5G Unlimited").build();

        when(mapper.toEntity(dto)).thenReturn(entity);
        when(hrefBuilder.buildProductHref(any())).thenReturn("http://localhost:8084/tmf-api/productInventoryManagement/v4/product/test-id");
        when(productRepository.save(any(Product.class))).thenReturn(entity);
        when(mapper.toDto(entity)).thenReturn(expected);

        ProductDto result = service.createProduct(dto);

        assertThat(result.getName()).isEqualTo("Jio 5G Unlimited");
        verify(eventPublisher).publishCreate(expected);
    }

    @Test
    void createProduct_invalidStatus_throwsIllegalArgument() {
        ProductCreateDto dto = ProductCreateDto.builder()
                .status("INVALID_STATUS")
                .build();

        assertThatThrownBy(() -> service.createProduct(dto))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Invalid status value");
    }

    @Test
    void getProduct_notFound_throwsProductNotFoundException() {
        when(productRepository.findByIdWithCollections("missing-id"))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getProduct("missing-id", null))
                .isInstanceOf(ProductNotFoundException.class)
                .hasMessageContaining("missing-id");
    }

    @Test
    void patchProduct_invalidStatusTransition_throwsException() {
        Product entity = Product.builder()
                .status(ProductStatusType.terminated)
                .build();
        entity.setId("id-1");

        when(productRepository.findByIdWithCollections("id-1"))
                .thenReturn(Optional.of(entity));

        ProductUpdateDto dto = ProductUpdateDto.builder().status("active").build();

        assertThatThrownBy(() -> service.patchProduct("id-1", dto))
                .isInstanceOf(InvalidStatusTransitionException.class)
                .hasMessageContaining("terminated");
    }

    @Test
    void deleteProduct_notFound_throwsException() {
        when(productRepository.findById("missing")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.deleteProduct("missing"))
                .isInstanceOf(ProductNotFoundException.class);
    }

    // ── PAUSE ────────────────────────────────────────────────

    private Product buildActiveProduct() {
        Product entity = Product.builder()
                .status(ProductStatusType.active)
                .name("Jio 5G Unlimited")
                .build();
        entity.setId("prod-1");
        RelatedParty customer = RelatedParty.builder()
                .partyId("cust-1")
                .role("Customer")
                .build();
        customer.setProduct(entity);
        entity.getRelatedParty().add(customer);
        return entity;
    }

    @Test
    void pauseProduct_fromActive_setsSuspendedAndPersistsResumeDateAndReason() {
        Product entity = buildActiveProduct();
        PauseProductRequestDto request = PauseProductRequestDto.builder()
                .resumeDate(LocalDate.now().plusDays(30))
                .reason("customer travel")
                .build();

        when(productRepository.findByIdWithCollections("prod-1")).thenReturn(Optional.of(entity));
        stubPauseLock(entity);
        when(productRepository.save(any(Product.class))).thenAnswer(inv -> inv.getArgument(0));
        ProductDto expected = ProductDto.builder().id("prod-1").status("suspended").build();
        when(mapper.toDto(any(Product.class))).thenReturn(expected);

        ProductDto result = service.pauseProduct("prod-1", request);

        ArgumentCaptor<Product> captor = ArgumentCaptor.forClass(Product.class);
        verify(productRepository).save(captor.capture());
        Product saved = captor.getValue();

        assertThat(saved.getStatus()).isEqualTo(ProductStatusType.suspended);
        assertThat(saved.getResumeDate()).isEqualTo(request.getResumeDate());
        assertThat(saved.getPauseReason()).isEqualTo("customer travel");
        assertThat(result).isEqualTo(expected);
    }

    @Test
    void pauseProduct_createsStatusHistoryEntryWithReasonAndResumeDate() {
        Product entity = buildActiveProduct();
        LocalDate resumeDate = LocalDate.now().plusDays(15);
        PauseProductRequestDto request = PauseProductRequestDto.builder()
                .resumeDate(resumeDate)
                .reason("customer travel")
                .build();

        when(productRepository.findByIdWithCollections("prod-1")).thenReturn(Optional.of(entity));
        stubPauseLock(entity);
        when(productRepository.save(any(Product.class))).thenAnswer(inv -> inv.getArgument(0));
        when(mapper.toDto(any(Product.class))).thenReturn(ProductDto.builder().id("prod-1").build());

        service.pauseProduct("prod-1", request);

        assertThat(entity.getStatusHistory()).hasSize(1);
        ProductStatusHistory history = entity.getStatusHistory().get(0);
        assertThat(history.getFromStatus()).isEqualTo("active");
        assertThat(history.getToStatus()).isEqualTo("suspended");
        assertThat(history.getReason()).isEqualTo("customer travel");
        assertThat(history.getResumeDate()).isEqualTo(resumeDate);
    }

    @Test
    void pauseProduct_publishesStateChangeEvent() {
        Product entity = buildActiveProduct();
        PauseProductRequestDto request = PauseProductRequestDto.builder()
                .resumeDate(LocalDate.now().plusDays(10))
                .reason("travel")
                .build();

        when(productRepository.findByIdWithCollections("prod-1")).thenReturn(Optional.of(entity));
        stubPauseLock(entity);
        when(productRepository.save(any(Product.class))).thenAnswer(inv -> inv.getArgument(0));
        ProductDto expected = ProductDto.builder().id("prod-1").status("suspended").build();
        when(mapper.toDto(any(Product.class))).thenReturn(expected);

        service.pauseProduct("prod-1", request);

        verify(eventPublisher).publishStateChange(expected);
    }

    @Test
    void pauseProduct_sendsPauseSmsViaCommunicationService() {
        Product entity = buildActiveProduct();
        LocalDate resumeDate = LocalDate.now().plusDays(10);
        PauseProductRequestDto request = PauseProductRequestDto.builder()
                .resumeDate(resumeDate)
                .reason("travel")
                .build();

        when(productRepository.findByIdWithCollections("prod-1")).thenReturn(Optional.of(entity));
        stubPauseLock(entity);
        when(productRepository.save(any(Product.class))).thenAnswer(inv -> inv.getArgument(0));
        when(mapper.toDto(any(Product.class))).thenReturn(ProductDto.builder().id("prod-1").build());

        service.pauseProduct("prod-1", request);

        ArgumentCaptor<String> bodyCaptor = ArgumentCaptor.forClass(String.class);
        verify(communicationClient).sendSms(eq("cust-1"), any(), any(), bodyCaptor.capture());
        assertThat(bodyCaptor.getValue()).contains(resumeDate.toString());
    }

    @Test
    void pauseProduct_alreadySuspended_throwsInvalidTransitionWithNoSideEffects() {
        Product entity = Product.builder().status(ProductStatusType.suspended).build();
        entity.setId("prod-1");

        when(productRepository.findByIdWithCollections("prod-1")).thenReturn(Optional.of(entity));

        PauseProductRequestDto request = PauseProductRequestDto.builder()
                .resumeDate(LocalDate.now().plusDays(10))
                .build();

        assertThatThrownBy(() -> service.pauseProduct("prod-1", request))
                .isInstanceOf(InvalidStatusTransitionException.class);

        verify(productRepository, never()).save(any());
        verify(eventPublisher, never()).publishStateChange(any());
        verify(communicationClient, never()).sendSms(any(), any(), any(), any());
    }

    @ParameterizedTest
    @EnumSource(value = ProductStatusType.class,
            names = {"cancelled", "terminated", "pendingActive", "pendingTerminate"})
    void pauseProduct_disallowedSourceStatuses_rejected(ProductStatusType status) {
        Product entity = Product.builder().status(status).build();
        entity.setId("prod-1");

        when(productRepository.findByIdWithCollections("prod-1")).thenReturn(Optional.of(entity));

        PauseProductRequestDto request = PauseProductRequestDto.builder()
                .resumeDate(LocalDate.now().plusDays(10))
                .build();

        assertThatThrownBy(() -> service.pauseProduct("prod-1", request))
                .isInstanceOf(InvalidStatusTransitionException.class);
    }

    @Test
    void pauseProduct_resumeDateToday_rejected() {
        Product entity = buildActiveProduct();
        when(productRepository.findByIdWithCollections("prod-1")).thenReturn(Optional.of(entity));

        PauseProductRequestDto request = PauseProductRequestDto.builder()
                .resumeDate(LocalDate.now())
                .build();

        assertThatThrownBy(() -> service.pauseProduct("prod-1", request))
                .isInstanceOf(IllegalArgumentException.class);

        assertThat(entity.getStatus()).isEqualTo(ProductStatusType.active);
        verify(productRepository, never()).save(any());
    }

    @Test
    void pauseProduct_resumeDateBeyond90Days_rejected() {
        Product entity = buildActiveProduct();
        when(productRepository.findByIdWithCollections("prod-1")).thenReturn(Optional.of(entity));

        PauseProductRequestDto request = PauseProductRequestDto.builder()
                .resumeDate(LocalDate.now().plusDays(91))
                .build();

        assertThatThrownBy(() -> service.pauseProduct("prod-1", request))
                .isInstanceOf(IllegalArgumentException.class);

        assertThat(entity.getStatus()).isEqualTo(ProductStatusType.active);
        verify(productRepository, never()).save(any());
    }

    // ── PAUSE LIMIT (rolling 12 months) ──────────────────────

    /** Stubs the pause lock and the fresh status read to return the entity's current status. */
    private void stubPauseLock(Product entity) {
        when(productRepository.lockById(entity.getId())).thenReturn(Optional.of(entity));
        when(productRepository.findStatusById(entity.getId())).thenReturn(Optional.of(entity.getStatus()));
    }

    /** A Clock whose instant() calls are counted, so the one-read-per-request rule can be asserted. */
    private static Clock countingClock(AtomicInteger calls, Instant instant) {
        return new Clock() {
            @Override public ZoneId getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(ZoneId zone) { return this; }
            @Override public Instant instant() { calls.incrementAndGet(); return instant; }
        };
    }

    private PauseProductRequestDto pauseRequest() {
        return PauseProductRequestDto.builder()
                .resumeDate(LocalDate.now().plusDays(10))
                .reason("travel")
                .build();
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1})
    void pauseProduct_firstAndSecondPauseInWindow_succeeds(int pausesAlreadyInWindow) {
        Product entity = buildActiveProduct();
        when(productRepository.findByIdWithCollections("prod-1")).thenReturn(Optional.of(entity));
        stubPauseLock(entity);
        when(productStatusHistoryRepository.countByProductIdAndToStatusAndChangedAtGreaterThanEqual(
                eq("prod-1"), eq("suspended"), any(OffsetDateTime.class))).thenReturn((long) pausesAlreadyInWindow);
        when(productRepository.save(any(Product.class))).thenAnswer(inv -> inv.getArgument(0));
        ProductDto expected = ProductDto.builder().id("prod-1").status("suspended").build();
        when(mapper.toDto(any(Product.class))).thenReturn(expected);

        ProductDto result = service.pauseProduct("prod-1", pauseRequest());

        assertThat(result).isEqualTo(expected);
        assertThat(entity.getStatus()).isEqualTo(ProductStatusType.suspended);
        verify(eventPublisher).publishStateChange(expected);
        verify(communicationClient).sendSms(eq("cust-1"), any(), any(), any());
    }

    @Test
    void pauseProduct_thirdPauseOverLimitOfTwo_rejectedWithNoWrites() {
        Product entity = buildActiveProduct();
        when(productRepository.findByIdWithCollections("prod-1")).thenReturn(Optional.of(entity));
        stubPauseLock(entity);
        when(productStatusHistoryRepository.countByProductIdAndToStatusAndChangedAtGreaterThanEqual(
                eq("prod-1"), eq("suspended"), any(OffsetDateTime.class))).thenReturn(2L);

        assertThatThrownBy(() -> service.pauseProduct("prod-1", pauseRequest()))
                .isInstanceOf(PauseLimitExceededException.class)
                .hasMessage("Subscription pause limit reached: at most 2 pauses per rolling 12 months");

        // C6 / C14: no status change, no history row, no event, no SMS
        assertThat(entity.getStatus()).isEqualTo(ProductStatusType.active);
        assertThat(entity.getPauseReason()).isNull();
        assertThat(entity.getResumeDate()).isNull();
        assertThat(entity.getStatusHistory()).isEmpty();
        verify(productStatusHistoryRepository, never()).save(any());
        verify(productRepository, never()).save(any());
        verify(eventPublisher, never()).publishStateChange(any());
        verify(communicationClient, never()).sendSms(any(), any(), any(), any());
    }

    @Test
    void pauseProduct_limitMessageNamesConfiguredMax() {
        ProductService limitThree = newService(FIXED_CLOCK, 3);
        Product entity = buildActiveProduct();
        when(productRepository.findByIdWithCollections("prod-1")).thenReturn(Optional.of(entity));
        stubPauseLock(entity);
        when(productStatusHistoryRepository.countByProductIdAndToStatusAndChangedAtGreaterThanEqual(
                eq("prod-1"), eq("suspended"), any(OffsetDateTime.class))).thenReturn(3L);

        assertThatThrownBy(() -> limitThree.pauseProduct("prod-1", pauseRequest()))
                .isInstanceOf(PauseLimitExceededException.class)
                .hasMessage("Subscription pause limit reached: at most 3 pauses per rolling 12 months");
    }

    @Test
    void pauseProduct_pauseExactlyTwelveMonthsOld_counts() {
        ProductService svc = newService(Clock.fixed(Instant.parse("2026-12-10T00:00:00Z"), ZoneOffset.UTC), 2);
        Product entity = buildActiveProduct();
        OffsetDateTime since = OffsetDateTime.parse("2025-12-10T00:00:00Z");
        when(productRepository.findByIdWithCollections("prod-1")).thenReturn(Optional.of(entity));
        stubPauseLock(entity);
        when(productStatusHistoryRepository.countByProductIdAndToStatusAndChangedAtGreaterThanEqual(
                "prod-1", "suspended", since)).thenReturn(2L);

        assertThatThrownBy(() -> svc.pauseProduct("prod-1", pauseRequest()))
                .isInstanceOf(PauseLimitExceededException.class);

        // C3: window start is exactly request time minus 12 months, inclusive
        verify(productStatusHistoryRepository).countByProductIdAndToStatusAndChangedAtGreaterThanEqual(
                "prod-1", "suspended", since);
    }

    @Test
    void pauseProduct_oldPauseOutsideWindow_windowStartPassedAndNotCounted() {
        ProductService svc = newService(Clock.fixed(Instant.parse("2026-12-10T00:00:00Z"), ZoneOffset.UTC), 2);
        Product entity = buildActiveProduct();
        OffsetDateTime since = OffsetDateTime.parse("2025-12-10T00:00:00Z");
        when(productRepository.findByIdWithCollections("prod-1")).thenReturn(Optional.of(entity));
        stubPauseLock(entity);
        // Repository excludes rows older than 'since'; the service must pass exactly that window start
        when(productStatusHistoryRepository.countByProductIdAndToStatusAndChangedAtGreaterThanEqual(
                "prod-1", "suspended", since)).thenReturn(0L);
        when(productRepository.save(any(Product.class))).thenAnswer(inv -> inv.getArgument(0));
        when(mapper.toDto(any(Product.class))).thenReturn(ProductDto.builder().id("prod-1").build());

        svc.pauseProduct("prod-1", pauseRequest());

        verify(productStatusHistoryRepository).countByProductIdAndToStatusAndChangedAtGreaterThanEqual(
                "prod-1", "suspended", since);
        assertThat(entity.getStatus()).isEqualTo(ProductStatusType.suspended);
    }

    @Test
    void pauseProduct_leapDayRequest_windowStartClampsToFebruary28() {
        // Assumption: OffsetDateTime.minusMonths(12) from 2028-02-29 clamps to 2027-02-28 (no 29 Feb in 2027)
        ProductService svc = newService(Clock.fixed(Instant.parse("2028-02-29T00:00:00Z"), ZoneOffset.UTC), 2);
        Product entity = buildActiveProduct();
        OffsetDateTime since = OffsetDateTime.parse("2027-02-28T00:00:00Z");
        when(productRepository.findByIdWithCollections("prod-1")).thenReturn(Optional.of(entity));
        stubPauseLock(entity);
        when(productStatusHistoryRepository.countByProductIdAndToStatusAndChangedAtGreaterThanEqual(
                "prod-1", "suspended", since)).thenReturn(0L);
        when(productRepository.save(any(Product.class))).thenAnswer(inv -> inv.getArgument(0));
        when(mapper.toDto(any(Product.class))).thenReturn(ProductDto.builder().id("prod-1").build());

        svc.pauseProduct("prod-1", pauseRequest());

        verify(productStatusHistoryRepository).countByProductIdAndToStatusAndChangedAtGreaterThanEqual(
                "prod-1", "suspended", since);
    }

    @Test
    void pauseProduct_clockReadOncePerRequest_historyAndWindowUseSameInstant() {
        AtomicInteger clockReads = new AtomicInteger();
        Instant now = Instant.parse("2026-12-10T00:00:00Z");
        ProductService svc = newService(countingClock(clockReads, now), 2);
        Product entity = buildActiveProduct();
        when(productRepository.findByIdWithCollections("prod-1")).thenReturn(Optional.of(entity));
        stubPauseLock(entity);
        when(productStatusHistoryRepository.countByProductIdAndToStatusAndChangedAtGreaterThanEqual(
                eq("prod-1"), eq("suspended"), any(OffsetDateTime.class))).thenReturn(0L);
        when(productRepository.save(any(Product.class))).thenAnswer(inv -> inv.getArgument(0));
        when(mapper.toDto(any(Product.class))).thenReturn(ProductDto.builder().id("prod-1").build());

        svc.pauseProduct("prod-1", pauseRequest());

        OffsetDateTime requestTime = OffsetDateTime.ofInstant(now, ZoneOffset.UTC);
        assertThat(clockReads.get()).isEqualTo(1);
        assertThat(entity.getStatusHistory()).hasSize(1);
        assertThat(entity.getStatusHistory().get(0).getChangedAt()).isEqualTo(requestTime);
        verify(productStatusHistoryRepository).countByProductIdAndToStatusAndChangedAtGreaterThanEqual(
                "prod-1", "suspended", requestTime.minusMonths(12));
    }

    @Test
    void pauseProduct_locksAndReadsFreshStatusBeforeCounting() {
        Product entity = buildActiveProduct();
        when(productRepository.findByIdWithCollections("prod-1")).thenReturn(Optional.of(entity));
        stubPauseLock(entity);
        when(productStatusHistoryRepository.countByProductIdAndToStatusAndChangedAtGreaterThanEqual(
                eq("prod-1"), eq("suspended"), any(OffsetDateTime.class))).thenReturn(0L);
        when(productRepository.save(any(Product.class))).thenAnswer(inv -> inv.getArgument(0));
        when(mapper.toDto(any(Product.class))).thenReturn(ProductDto.builder().id("prod-1").build());

        service.pauseProduct("prod-1", pauseRequest());

        InOrder inOrder = inOrder(productRepository, productStatusHistoryRepository);
        inOrder.verify(productRepository).lockById("prod-1");
        inOrder.verify(productRepository).findStatusById("prod-1");
        inOrder.verify(productStatusHistoryRepository).countByProductIdAndToStatusAndChangedAtGreaterThanEqual(
                eq("prod-1"), eq("suspended"), any(OffsetDateTime.class));
    }

    @Test
    void pauseProduct_alreadySuspendedOverLimit_givesInvalidTransitionAndCountNotCalled() {
        Product entity = Product.builder().status(ProductStatusType.suspended).build();
        entity.setId("prod-1");
        when(productRepository.findByIdWithCollections("prod-1")).thenReturn(Optional.of(entity));

        assertThatThrownBy(() -> service.pauseProduct("prod-1", pauseRequest()))
                .isInstanceOf(InvalidStatusTransitionException.class);

        verify(productStatusHistoryRepository, never())
                .countByProductIdAndToStatusAndChangedAtGreaterThanEqual(any(), any(), any());
    }

    @Test
    void pauseProduct_raceLoserFreshStatusSuspended_givesInvalidTransitionAndCountNotCalled() {
        // Snapshot read saw Active, but the winner committed a suspension before this request got the lock
        Product entity = buildActiveProduct();
        when(productRepository.findByIdWithCollections("prod-1")).thenReturn(Optional.of(entity));
        when(productRepository.lockById("prod-1")).thenReturn(Optional.of(entity));
        when(productRepository.findStatusById("prod-1")).thenReturn(Optional.of(ProductStatusType.suspended));

        assertThatThrownBy(() -> service.pauseProduct("prod-1", pauseRequest()))
                .isInstanceOf(InvalidStatusTransitionException.class);

        verify(productStatusHistoryRepository, never())
                .countByProductIdAndToStatusAndChangedAtGreaterThanEqual(any(), any(), any());
        verify(productRepository, never()).save(any());
        verify(eventPublisher, never()).publishStateChange(any());
    }

    @Test
    void pauseProduct_countQueryIncludesPatchWrittenSuspensions() {
        // C12: the count is keyed only on toStatus = suspended, so a PATCH-written suspension (no reason,
        // no resume date) is counted like any other pause
        Product entity = buildActiveProduct();
        when(productRepository.findByIdWithCollections("prod-1")).thenReturn(Optional.of(entity));
        stubPauseLock(entity);
        when(productStatusHistoryRepository.countByProductIdAndToStatusAndChangedAtGreaterThanEqual(
                eq("prod-1"), eq("suspended"), any(OffsetDateTime.class))).thenReturn(2L);

        assertThatThrownBy(() -> service.pauseProduct("prod-1", pauseRequest()))
                .isInstanceOf(PauseLimitExceededException.class);

        verify(productStatusHistoryRepository).countByProductIdAndToStatusAndChangedAtGreaterThanEqual(
                eq("prod-1"), eq("suspended"), any(OffsetDateTime.class));
    }

    @Test
    void pauseProduct_autoResumedPauseStillCounted_limitReached() {
        // C5: product is active again after an auto-resume, but the earlier pause row still counts
        Product entity = buildActiveProduct();
        when(productRepository.findByIdWithCollections("prod-1")).thenReturn(Optional.of(entity));
        stubPauseLock(entity);
        when(productStatusHistoryRepository.countByProductIdAndToStatusAndChangedAtGreaterThanEqual(
                eq("prod-1"), eq("suspended"), any(OffsetDateTime.class))).thenReturn(2L);

        assertThatThrownBy(() -> service.pauseProduct("prod-1", pauseRequest()))
                .isInstanceOf(PauseLimitExceededException.class);
        assertThat(entity.getStatus()).isEqualTo(ProductStatusType.active);
    }

    // ── AUTO-RESUME ──────────────────────────────────────────

    @Test
    void autoResumeExpiredPauses_resumesDueProducts() {
        Product due = Product.builder()
                .status(ProductStatusType.suspended)
                .resumeDate(LocalDate.now().minusDays(1))
                .build();
        due.setId("prod-due");

        Page<Product> page = new PageImpl<>(List.of(due), PageRequest.of(0, 100), 1);
        when(productRepository.findByStatus(eq(ProductStatusType.suspended), any(Pageable.class)))
                .thenReturn(page);
        when(productRepository.save(any(Product.class))).thenAnswer(inv -> inv.getArgument(0));
        ProductDto expected = ProductDto.builder().id("prod-due").status("active").build();
        when(mapper.toDto(any(Product.class))).thenReturn(expected);

        service.autoResumeExpiredPauses();

        ArgumentCaptor<Product> captor = ArgumentCaptor.forClass(Product.class);
        verify(productRepository).save(captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo(ProductStatusType.active);
        assertThat(captor.getValue().getStatusHistory()).hasSize(1);
        verify(eventPublisher).publishStateChange(expected);
    }

    @Test
    void autoResumeExpiredPauses_noElapsedResumeDates_doesNothing() {
        Product notDue = Product.builder()
                .status(ProductStatusType.suspended)
                .resumeDate(LocalDate.now().plusDays(5))
                .build();
        notDue.setId("prod-not-due");

        Page<Product> page = new PageImpl<>(List.of(notDue), PageRequest.of(0, 100), 1);
        when(productRepository.findByStatus(eq(ProductStatusType.suspended), any(Pageable.class)))
                .thenReturn(page);

        service.autoResumeExpiredPauses();

        verify(productRepository, never()).save(any());
        verify(eventPublisher, never()).publishStateChange(any());
    }

    // ── getStatusHistory ───────────────────────────────────────

    @Test
    void getStatusHistory_validAuth_returnsOrderedHistory() {
        Product product = Product.builder()
                .relatedParty(List.of(RelatedParty.builder()
                        .partyId("cust-001")
                        .role("Customer")
                        .build()))
                .build();
        product.setId("id-1");

        OffsetDateTime t1 = OffsetDateTime.parse("2024-01-01T00:00:00Z");
        OffsetDateTime t2 = OffsetDateTime.parse("2024-02-01T00:00:00Z");
        ProductStatusHistory h1 = ProductStatusHistory.builder()
                .fromStatus(null).toStatus("created").reason("Product created").changedAt(t1).build();
        ProductStatusHistory h2 = ProductStatusHistory.builder()
                .fromStatus("created").toStatus("active").reason("Activated").changedAt(t2).build();

        when(productRepository.findByIdWithCollections("id-1")).thenReturn(Optional.of(product));
        when(productStatusHistoryRepository.findByProductIdOrderByChangedAtAsc("id-1"))
                .thenReturn(List.of(h1, h2));

        List<ProductStatusHistoryDto> result = service.getStatusHistory("id-1", "cust-001");

        assertThat(result).hasSize(2);
        assertThat(result.get(0).getToStatus()).isEqualTo("created");
        assertThat(result.get(0).getChangedAt()).isEqualTo(t1);
        assertThat(result.get(1).getFromStatus()).isEqualTo("created");
        assertThat(result.get(1).getToStatus()).isEqualTo("active");
        assertThat(result.get(1).getChangedAt()).isEqualTo(t2);
    }

    @Test
    void getStatusHistory_accessDenied_throwsProductNotFoundException() {
        Product product = Product.builder()
                .relatedParty(List.of(RelatedParty.builder()
                        .partyId("cust-A")
                        .role("Customer")
                        .build()))
                .build();
        product.setId("id-1");

        when(productRepository.findByIdWithCollections("id-1")).thenReturn(Optional.of(product));

        assertThatThrownBy(() -> service.getStatusHistory("id-1", "cust-B"))
                .isInstanceOf(ProductNotFoundException.class);
    }

    @Test
    void getStatusHistory_notFound_throwsProductNotFoundException() {
        when(productRepository.findByIdWithCollections("missing-id")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getStatusHistory("missing-id", "cust-001"))
                .isInstanceOf(ProductNotFoundException.class)
                .hasMessageContaining("missing-id");
    }

    @Test
    void getStatusHistory_emptyHistory_returnsEmptyList() {
        Product product = Product.builder()
                .relatedParty(List.of(RelatedParty.builder()
                        .partyId("cust-001")
                        .role("Customer")
                        .build()))
                .build();
        product.setId("id-1");

        when(productRepository.findByIdWithCollections("id-1")).thenReturn(Optional.of(product));
        when(productStatusHistoryRepository.findByProductIdOrderByChangedAtAsc("id-1"))
                .thenReturn(List.of());

        List<ProductStatusHistoryDto> result = service.getStatusHistory("id-1", "cust-001");

        assertThat(result).isEmpty();
    }
}
