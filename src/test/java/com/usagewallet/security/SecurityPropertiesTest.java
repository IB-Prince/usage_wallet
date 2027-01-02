package com.usagewallet.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.Objects;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.diagnostics.FailureAnalyzer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.io.support.SpringFactoriesLoader;
import org.springframework.core.io.support.SpringFactoriesLoader.ArgumentResolver;
import org.springframework.mock.env.MockEnvironment;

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

    /** The second password has 37 characters but 74 bytes, and BCrypt counts bytes. */
    @ParameterizedTest
    @ValueSource(strings = { "a-long-password-that-must-never-be-logged-a-long-password-that-must-never-be-logged",
            "ééééééééééééééééééééééééééééééééééééé", "too-short" })
    void rejectedPasswordIsNotLogged(String password) {
        app.withPropertyValues("usage-wallet.security.service-password=" + password).run(context -> {
            assertThat(context).hasFailed();
            var trace = new StringWriter();
            context.getStartupFailure().printStackTrace(new PrintWriter(trace));
            // The same report that Spring Boot logs when the app cannot start.
            var report = SpringFactoriesLoader.forDefaultResourceLocation().load(FailureAnalyzer.class,
                    ArgumentResolver.of(BeanFactory.class, new DefaultListableBeanFactory())
                            .and(Environment.class, new MockEnvironment())).stream()
                    .map(analyzer -> analyzer.analyze(context.getStartupFailure())).filter(Objects::nonNull)
                    .map(analysis -> analysis.getDescription() + analysis.getAction()).toList();
            assertThat(trace + report.toString()).contains("servicePassword must have 16 to 72 bytes")
                    .doesNotContain(password);
        });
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
