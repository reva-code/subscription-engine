package com.jio.productinventory.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Startup behaviour of app.subscription-pause.max-pauses. Uses a bare context runner so the
 * failing-startup cases do not share the SpringBoot test context.
 */
class SubscriptionPausePropertiesStartupTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(SubscriptionPauseConfig.class);

    @Test
    void maxPauses_unset_defaultsToTwo() {
        runner.run(ctx -> {
            assertThat(ctx).hasNotFailed();
            assertThat(ctx.getBean(SubscriptionPauseProperties.class).maxPauses()).isEqualTo(2);
        });
    }

    @Test
    void maxPauses_configuredValue_isBound() {
        runner.withPropertyValues("app.subscription-pause.max-pauses=5").run(ctx -> {
            assertThat(ctx).hasNotFailed();
            assertThat(ctx.getBean(SubscriptionPauseProperties.class).maxPauses()).isEqualTo(5);
        });
    }

    @Test
    void maxPauses_zero_failsStartup() {
        runner.withPropertyValues("app.subscription-pause.max-pauses=0").run(ctx ->
                assertThat(ctx.getStartupFailure()).isNotNull());
    }

    @Test
    void maxPauses_negative_failsStartup() {
        runner.withPropertyValues("app.subscription-pause.max-pauses=-1").run(ctx ->
                assertThat(ctx.getStartupFailure()).isNotNull());
    }
}
