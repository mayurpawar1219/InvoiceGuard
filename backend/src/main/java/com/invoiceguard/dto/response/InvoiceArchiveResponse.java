package com.invoiceguard.dto.response;

import com.invoiceguard.entity.Invoice;

import java.time.Instant;

public record InvoiceArchiveResponse(
        Long id,
        boolean archived,
        Instant archivedAt,
        String message
) {
    public static InvoiceArchiveResponse from(Invoice invoice) {
        return new InvoiceArchiveResponse(
                invoice.getId(),
                invoice.isArchived(),
                invoice.getArchivedAt(),
                "Invoice archived and active duplicate lock released."
        );
    }
}
