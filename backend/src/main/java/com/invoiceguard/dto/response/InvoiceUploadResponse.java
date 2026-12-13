package com.invoiceguard.dto.response;

import com.invoiceguard.entity.Invoice;
import com.invoiceguard.enums.ReviewStatus;
import com.invoiceguard.enums.VerificationStatus;

import java.time.Instant;

public record InvoiceUploadResponse(
        Long id,
        String originalFileName,
        String contentType,
        long fileSizeBytes,
        String fileSha256,
        VerificationStatus verificationStatus,
        ReviewStatus reviewStatus,
        Instant createdAt,
        String message
) {
    public static InvoiceUploadResponse from(Invoice invoice) {
        return new InvoiceUploadResponse(
                invoice.getId(),
                invoice.getOriginalFileName(),
                invoice.getContentType(),
                invoice.getFileSizeBytes(),
                invoice.getFileSha256(),
                invoice.getVerificationStatus(),
                invoice.getReviewStatus(),
                invoice.getCreatedAt(),
                "Invoice document uploaded and queued for extraction."
        );
    }
}
