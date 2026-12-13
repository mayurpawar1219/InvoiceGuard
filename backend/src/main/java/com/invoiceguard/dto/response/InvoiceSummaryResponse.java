package com.invoiceguard.dto.response;

import com.invoiceguard.entity.Invoice;
import com.invoiceguard.enums.ReviewStatus;
import com.invoiceguard.enums.VerificationStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

public record InvoiceSummaryResponse(
        Long id,
        String vendorName,
        String invoiceNumber,
        LocalDate invoiceDate,
        LocalDate dueDate,
        String currency,
        BigDecimal grandTotal,
        VerificationStatus verificationStatus,
        ReviewStatus reviewStatus,
        String originalFileName,
        boolean archived,
        Instant createdAt,
        Instant updatedAt
) {
    public static InvoiceSummaryResponse from(Invoice invoice) {
        return new InvoiceSummaryResponse(
                invoice.getId(),
                invoice.getVendorName(),
                invoice.getInvoiceNumber(),
                invoice.getInvoiceDate(),
                invoice.getDueDate(),
                invoice.getCurrency(),
                invoice.getGrandTotal(),
                invoice.getVerificationStatus(),
                invoice.getReviewStatus(),
                invoice.getOriginalFileName(),
                invoice.isArchived(),
                invoice.getCreatedAt(),
                invoice.getUpdatedAt()
        );
    }
}
