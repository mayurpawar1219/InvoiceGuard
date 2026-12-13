package com.invoiceguard.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record RejectInvoiceRequest(
        Long expectedVersion,
        @NotBlank(message = "Rejection reason is required.")
        @Size(max = 500, message = "Rejection reason must not exceed 500 characters.")
        String reason,
        @Size(max = 120, message = "performedBy must not exceed 120 characters.")
        String performedBy
) {
}