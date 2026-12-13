package com.invoiceguard.config;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

import java.math.BigDecimal;

@Validated
@ConfigurationProperties(prefix = "invoiceguard.extraction")
public record ExtractionProperties(
        @Positive
        @DefaultValue("45")
        int timeoutSeconds,

        @Positive
        @DefaultValue("40000")
        int maxPdfTextChars,

        @Positive
        @DefaultValue("40")
        int minPdfTextNonWhitespaceChars,

        @DecimalMin("0.0")
        @DecimalMax("1.0")
        @DefaultValue("0.75")
        BigDecimal minConfidenceThreshold,

        @Positive
        @DefaultValue("4")
        int maxConcurrency,

        @Positive
        @DefaultValue("16")
        int queueCapacity,

        @Min(0)
        @Max(3)
        @DefaultValue("1")
        int maxRetries,

        @PositiveOrZero
        @DefaultValue("500")
        long retryDelayMillis
) {
    @ConstructorBinding
    public ExtractionProperties {
    }

    public ExtractionProperties(
            int timeoutSeconds,
            int maxPdfTextChars,
            int minPdfTextNonWhitespaceChars,
            BigDecimal minConfidenceThreshold,
            int maxConcurrency,
            int queueCapacity
    ) {
        this(
                timeoutSeconds,
                maxPdfTextChars,
                minPdfTextNonWhitespaceChars,
                minConfidenceThreshold,
                maxConcurrency,
                queueCapacity,
                1,
                500L
        );
    }
}
