package com.invoiceguard.entity;

import com.invoiceguard.enums.IssueSeverity;
import com.invoiceguard.enums.IssueType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.Objects;

@Entity
@Table(name = "verification_issues")
public class VerificationIssue {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "invoice_id", nullable = false)
    private Invoice invoice;

    @Column(name = "field_name", length = 100)
    private String fieldName;

    @Enumerated(EnumType.STRING)
    @Column(name = "issue_type", nullable = false, length = 50)
    private IssueType issueType;

    @Enumerated(EnumType.STRING)
    @Column(name = "severity", nullable = false, length = 20)
    private IssueSeverity severity;

    @Column(name = "message", nullable = false, length = 1000)
    private String message;

    @Column(name = "blocks_approval", nullable = false)
    private boolean blocksApproval;

    @Column(name = "resolved", nullable = false)
    private boolean resolved;

    @Column(name = "created_at", nullable = false, updatable = false, columnDefinition = "DATETIME(6)")
    private Instant createdAt;

    @Column(name = "resolved_at", columnDefinition = "DATETIME(6)")
    private Instant resolvedAt;

    protected VerificationIssue() {
        // Required by JPA
    }

    private VerificationIssue(
            Invoice invoice,
            String fieldName,
            IssueType issueType,
            IssueSeverity severity,
            String message,
            boolean blocksApproval
    ) {
        this.invoice = Objects.requireNonNull(invoice, "invoice must not be null");
        this.fieldName = fieldName;
        this.issueType = Objects.requireNonNull(issueType, "issueType must not be null");
        this.severity = Objects.requireNonNull(severity, "severity must not be null");
        if (message == null || message.isBlank()) {
            throw new IllegalArgumentException("message must not be blank");
        }
        this.message = message;
        this.blocksApproval = blocksApproval;
        this.resolved = false;
    }

    public static VerificationIssue create(
            Invoice invoice,
            String fieldName,
            IssueType issueType,
            IssueSeverity severity,
            String message,
            boolean blocksApproval
    ) {
        return new VerificationIssue(invoice, fieldName, issueType, severity, message, blocksApproval);
    }

    @PrePersist
    void onCreate() {
        this.createdAt = Instant.now();
    }

    public void resolve(Instant resolvedAt) {
        resolveWithReason(resolvedAt, null);
    }

    public void resolveWithReason(Instant resolvedAt, String reason) {
        if (this.resolved) {
            throw new IllegalStateException("VerificationIssue is already resolved");
        }
        this.resolved = true;
        this.resolvedAt = Objects.requireNonNull(resolvedAt, "resolvedAt must not be null");
        if (reason != null && !reason.isBlank()) {
            String suffix = " [Resolved: " + reason.trim() + "]";
            int maxBase = Math.max(0, 1000 - suffix.length());
            String base = this.message.length() > maxBase ? this.message.substring(0, maxBase) : this.message;
            this.message = base + suffix;
        }
    }

    public void supersede(Instant resolvedAt, String reason) {
        if (this.resolved) {
            return;
        }
        this.resolved = true;
        this.resolvedAt = Objects.requireNonNull(resolvedAt, "resolvedAt must not be null");
        if (reason != null && !reason.isBlank()) {
            String suffix = " [Superseded: " + reason + "]";
            int maxBase = Math.max(0, 1000 - suffix.length());
            String base = this.message.length() > maxBase ? this.message.substring(0, maxBase) : this.message;
            this.message = base + suffix;
        }
    }

    public Long getId() {
        return id;
    }

    public Invoice getInvoice() {
        return invoice;
    }

    public String getFieldName() {
        return fieldName;
    }

    public IssueType getIssueType() {
        return issueType;
    }

    public IssueSeverity getSeverity() {
        return severity;
    }

    public String getMessage() {
        return message;
    }

    public boolean isBlocksApproval() {
        return blocksApproval;
    }

    public boolean isResolved() {
        return resolved;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getResolvedAt() {
        return resolvedAt;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof VerificationIssue that)) {
            return false;
        }
        return id != null && id.equals(that.id);
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }
}
