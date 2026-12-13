package com.invoiceguard.dto.response;

import com.invoiceguard.entity.Invoice;
import com.invoiceguard.enums.ReviewStatus;
import com.invoiceguard.enums.VerificationStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

public record InvoiceDetailResponse(
        Long id,
        String vendorName,
        String normalizedVendorName,
        String invoiceNumber,
        String normalizedInvoiceNumber,
        LocalDate invoiceDate,
        LocalDate dueDate,
        String currency,
        BigDecimal subtotal,
        BigDecimal taxAmount,
        BigDecimal grandTotal,
        VerificationStatus verificationStatus,
        ReviewStatus reviewStatus,
        String originalFileName,
        String contentType,
        long fileSizeBytes,
        String fileSha256,
        boolean archived,
        Instant archivedAt,
        Long version,
        Instant createdAt,
        Instant updatedAt,
        int itemCount,
        int unresolvedIssueCount,
        int unresolvedBlockingIssueCount
) {
    public static InvoiceDetailResponse from(
            Invoice invoice,
            int itemCount,
            int unresolvedIssueCount,
            int unresolvedBlockingIssueCount
    ) {
        return new InvoiceDetailResponse(
                invoice.getId(),
                invoice.getVendorName(),
                invoice.getNormalizedVendorName(),
                invoice.getInvoiceNumber(),
                invoice.getNormalizedInvoiceNumber(),
                invoice.getInvoiceDate(),
                invoice.getDueDate(),
                invoice.getCurrency(),
                invoice.getSubtotal(),
                invoice.getTaxAmount(),
                invoice.getGrandTotal(),
                invoice.getVerificationStatus(),
                invoice.getReviewStatus(),
                invoice.getOriginalFileName(),
                invoice.getContentType(),
                invoice.getFileSizeBytes(),
                invoice.getFileSha256(),
                invoice.isArchived(),
                invoice.getArchivedAt(),
                invoice.getVersion(),
                invoice.getCreatedAt(),
                invoice.getUpdatedAt(),
                itemCount,
                unresolvedIssueCount,
                unresolvedBlockingIssueCount
        );
    }
}
