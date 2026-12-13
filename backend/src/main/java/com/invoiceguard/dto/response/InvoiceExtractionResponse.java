package com.invoiceguard.dto.response;

import com.invoiceguard.enums.ReviewStatus;
import com.invoiceguard.enums.VerificationStatus;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

public record InvoiceExtractionResponse(
        Long invoiceId,
        VerificationStatus verificationStatus,
        ReviewStatus reviewStatus,
        String vendorName,
        String invoiceNumber,
        LocalDate invoiceDate,
        LocalDate dueDate,
        String currency,
        BigDecimal subtotal,
        BigDecimal taxAmount,
        BigDecimal grandTotal,
        int extractedItemCount,
        int createdIssueCount,
        String extractionMode,
        String confidenceNote,
        List<UncertainFieldMetadata> uncertainFields
) {
    public record UncertainFieldMetadata(
            String fieldName,
            BigDecimal confidence,
            String reason
    ) {
    }
}
