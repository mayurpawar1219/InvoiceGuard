package com.invoiceguard.dto.response;

import com.invoiceguard.entity.VerificationIssue;
import com.invoiceguard.enums.IssueSeverity;
import com.invoiceguard.enums.IssueType;

import java.time.Instant;

public record VerificationIssueResponse(
        Long id,
        String fieldName,
        IssueType issueType,
        IssueSeverity severity,
        String message,
        boolean blocksApproval,
        boolean resolved,
        Instant createdAt,
        Instant resolvedAt
) {
    public static VerificationIssueResponse from(VerificationIssue issue) {
        return new VerificationIssueResponse(
                issue.getId(),
                issue.getFieldName(),
                issue.getIssueType(),
                issue.getSeverity(),
                issue.getMessage(),
                issue.isBlocksApproval(),
                issue.isResolved(),
                issue.getCreatedAt(),
                issue.getResolvedAt()
        );
    }
}
