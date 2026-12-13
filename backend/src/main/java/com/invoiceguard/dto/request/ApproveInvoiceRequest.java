package com.invoiceguard.dto.request;

import jakarta.validation.constraints.Size;

public record ApproveInvoiceRequest(
        Long expectedVersion,
        Boolean overrideBlockingIssues,
        @Size(max = 500, message = "overrideJustification must not exceed 500 characters.")
        String overrideJustification,
        @Size(max = 80, message = "approverRole must not exceed 80 characters.")
        String approverRole,
        @Size(max = 120, message = "performedBy must not exceed 120 characters.")
        String performedBy
) {
    public boolean isOverrideRequested() {
        return Boolean.TRUE.equals(overrideBlockingIssues);
    }
}