package com.usagewallet.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.usagewallet.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;

/** The demo page switched on. SecurityTest checks that it is off by default. */
@IntegrationTest
@TestPropertySource(properties = "DEMO_PAGE=true")
class DemoPageTest {

    @Autowired
    RestTestClient http;

    @ParameterizedTest
    @ValueSource(strings = { "/", "/app.js" })
    void pageIsPublic(String path) {
        http.get().uri(path).exchange().expectStatus().isOk();
    }

    @Test
    void pageDoesNotStoreThePassword() {
        http.get().uri("/app.js").exchange().expectBody(String.class)
                .value(script -> assertThat(script).doesNotContain("sessionStorage", "localStorage", "document.cookie"));
    }
}
