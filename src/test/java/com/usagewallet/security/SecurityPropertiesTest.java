package com.usagewallet.security;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

class SecurityPropertiesTest {

    final ApplicationContextRunner app = new ApplicationContextRunner()
            .withUserConfiguration(Config.class)
            .withPropertyValues("usage-wallet.security.admin-password=a-long-enough-password");

    @ParameterizedTest
    @ValueSource(strings = { "", "fifteen-chars-x" })
    void refusesToStartWithAWeakPassword(String password) {
        app.withPropertyValues("usage-wallet.security.service-password=" + password)
                .run(context -> assertThat(context).getFailure().hasStackTraceContaining("servicePassword"));
    }

    @Test
    void startsWithStrongPasswords() {
        app.withPropertyValues("usage-wallet.security.service-password=sixteen-chars-xx")
                .run(context -> assertThat(context).hasNotFailed());
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(SecurityProperties.class)
    static class Config {
    }
}
