package com.jio.productinventory.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.auditing.DateTimeProvider;
import org.springframework.data.jpa.repository.config.EnableJpaAuditing;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

import java.time.OffsetDateTime;
import java.util.Optional;

@Configuration
@EnableJpaAuditing(dateTimeProviderRef = "auditingDateTimeProvider")
@EnableJpaRepositories(basePackages = "com.jio.productinventory.repository")
public class JpaConfig {
    // Spring Security integration point: override AuditorAware to pull from JWT principal.
    // Currently returns empty (no auth context in MVP).

    // Product's @CreatedDate/@LastModifiedDate fields are OffsetDateTime. The default provider supplies
    // LocalDateTime, which Spring Data cannot convert, so every Product save failed.
    @Bean
    public DateTimeProvider auditingDateTimeProvider() {
        return () -> Optional.of(OffsetDateTime.now());
    }
}
