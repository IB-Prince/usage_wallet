package com.usagewallet.security;

import java.nio.charset.StandardCharsets;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Checked here and not with annotations, because a validation error would print the rejected password in the logs. */
@ConfigurationProperties("usage-wallet.security")
record SecurityProperties(String servicePassword, String adminPassword) {

    SecurityProperties {
        check("servicePassword", servicePassword);
        check("adminPassword", adminPassword);
    }

    /** The maximum is the longest input BCrypt accepts. */
    private static void check(String name, String password) {
        int bytes = password == null ? 0 : password.getBytes(StandardCharsets.UTF_8).length;
        if (bytes < 16 || bytes > 72) {
            throw new IllegalArgumentException(name + " must have 16 to 72 bytes");
        }
    }

    @Override
    public String toString() {
        return "SecurityProperties[hidden]";
    }
}
