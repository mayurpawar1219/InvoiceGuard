package com.invoiceguard.config;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

import java.math.BigDecimal;
import java.math.RoundingMode;

@Validated
@ConfigurationProperties(prefix = "invoiceguard.validation")
public record ValidationProperties(
        @NotNull
        @DecimalMin("0.00")
        @DefaultValue("0.01")
        BigDecimal roundingTolerance,

        @NotNull
        @DefaultValue("HALF_UP")
        RoundingMode roundingMode,

        @DefaultValue("false")
        boolean allowCurrencyFallback,

        String fallbackCurrencyCode
) {
}
