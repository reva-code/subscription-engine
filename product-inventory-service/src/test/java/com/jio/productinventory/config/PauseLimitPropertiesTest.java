package com.jio.productinventory.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import static org.assertj.core.api.Assertions.assertThat;

class PauseLimitPropertiesTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(Config.class);

    @Configuration
    @EnableConfigurationProperties(PauseLimitProperties.class)
    static class Config {
    }

    @Test
    void absentProperty_defaultsTo2() {
        runner.run(context -> assertThat(context.getBean(PauseLimitProperties.class).getMaxPauses())
                .isEqualTo(2));
    }

    @Test
    void configuredValue_isBound() {
        runner.withPropertyValues("app.subscription-pause.max-pauses=3")
                .run(context -> assertThat(context.getBean(PauseLimitProperties.class).getMaxPauses())
                        .isEqualTo(3));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "abc"})
    void invalidValue_failsStartupNamingTheProperty(String value) {
        runner.withPropertyValues("app.subscription-pause.max-pauses=" + value)
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasStackTraceContaining("app.subscription-pause.max-pauses");
                });
    }
}
