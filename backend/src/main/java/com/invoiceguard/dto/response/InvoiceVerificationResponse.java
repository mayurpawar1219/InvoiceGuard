package com.invoiceguard.dto.response;

import com.invoiceguard.enums.ReviewStatus;
import com.invoiceguard.enums.VerificationStatus;

import java.time.Instant;
import java.util.List;

public record InvoiceVerificationResponse(
        Long invoiceId,
        VerificationStatus verificationStatus,
        ReviewStatus reviewStatus,
        boolean readyForApproval,
        List<VerificationCheckResult> passedChecks,
        List<VerificationCheckResult> failedChecks,
        List<VerificationCheckResult> warnings,
        List<VerificationCheckResult> notVerifiableChecks,
        List<VerificationIssueResponse> blockingIssues,
        List<PotentialDuplicateReference> potentialDuplicates,
        Instant verifiedAt
) {
}
