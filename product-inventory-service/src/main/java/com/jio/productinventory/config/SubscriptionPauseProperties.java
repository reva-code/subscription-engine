package com.jio.productinventory.config;

import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * Maximum number of subscription pauses a product may start within a rolling 12-month window.
 */
@Validated
@ConfigurationProperties(prefix = "app.subscription-pause")
public record SubscriptionPauseProperties(@DefaultValue("2") @Min(1) int maxPauses) {
}
