package com.jio.productinventory.config;

import jakarta.validation.constraints.Min;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;

/**
 * Subscription pause limit. Bound once at startup; a change needs a restart.
 */
@Component
@ConfigurationProperties(prefix = "app.subscription-pause")
@Validated
@Getter
@Setter
public class PauseLimitProperties {

    /** Maximum pauses of one product in any rolling 12-month period. */
    @Min(value = 1, message = "app.subscription-pause.max-pauses must be an integer of at least 1")
    private int maxPauses = 2;
}
