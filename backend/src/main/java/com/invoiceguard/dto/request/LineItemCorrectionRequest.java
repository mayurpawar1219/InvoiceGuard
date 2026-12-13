package com.invoiceguard.dto.request;

import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

public record LineItemCorrectionRequest(
        @NotNull(message = "lineNumber is required.")
        @Min(value = 1, message = "lineNumber must be at least 1.")
        Integer lineNumber,
        @Size(max = 500, message = "Line description must not exceed 500 characters.")
        String description,
        @Digits(integer = 15, fraction = 4, message = "quantity must have at most 15 integer digits and 4 decimal places.")
        BigDecimal quantity,
        @Digits(integer = 15, fraction = 4, message = "unitPrice must have at most 15 integer digits and 4 decimal places.")
        BigDecimal unitPrice,
        @Digits(integer = 17, fraction = 2, message = "lineTotal must have at most 17 integer digits and 2 decimal places.")
        BigDecimal lineTotal
) {
}