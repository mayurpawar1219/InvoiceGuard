package com.invoiceguard.dto.response;

import com.invoiceguard.enums.ReviewStatus;
import com.invoiceguard.enums.VerificationStatus;

import java.time.Instant;

public record InvoiceReviewDecisionResponse(
        Long invoiceId,
        VerificationStatus verificationStatus,
        ReviewStatus reviewStatus,
        Long version,
        boolean overridden,
        String performedBy,
        String decisionReason,
        Instant decidedAt
) {
}