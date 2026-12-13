package com.invoiceguard.config;

import jakarta.validation.constraints.NotEmpty;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

import java.util.List;

@Validated
@ConfigurationProperties(prefix = "invoiceguard.cors")
public record CorsProperties(
        @NotEmpty
        @DefaultValue("http://localhost:5173")
        List<String> allowedOrigins
) {
}
