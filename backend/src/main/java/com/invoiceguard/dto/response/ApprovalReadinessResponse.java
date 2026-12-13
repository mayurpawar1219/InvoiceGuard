package com.invoiceguard.dto.response;

import com.invoiceguard.enums.ReviewStatus;
import com.invoiceguard.enums.VerificationStatus;

import java.util.List;

public record ApprovalReadinessResponse(
        Long invoiceId,
        boolean archived,
        VerificationStatus verificationStatus,
        ReviewStatus reviewStatus,
        boolean hasBlockingIssues,
        int unresolvedBlockingIssueCount,
        int unverifiedLineItemCount,
        List<String> unverifiedLineItemDetails,
        boolean staleVerificationDetected,
        boolean readyForApproval,
        String summary,
        List<VerificationIssueResponse> blockingIssues
) {
}
