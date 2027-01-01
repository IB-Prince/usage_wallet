package com.usagewallet.security;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** The maximum is the longest input BCrypt accepts. */
@Validated
@ConfigurationProperties("usage-wallet.security")
record SecurityProperties(
        @NotNull @Size(min = 16, max = 72) String servicePassword,
        @NotNull @Size(min = 16, max = 72) String adminPassword) {

    @Override
    public String toString() {
        return "SecurityProperties[hidden]";
    }
}
