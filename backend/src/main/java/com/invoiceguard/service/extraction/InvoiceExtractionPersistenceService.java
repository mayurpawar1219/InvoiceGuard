package com.invoiceguard.service.extraction;

import com.invoiceguard.dto.response.InvoiceExtractionResponse;
import com.invoiceguard.entity.AuditLog;
import com.invoiceguard.entity.Invoice;
import com.invoiceguard.entity.InvoiceItem;
import com.invoiceguard.entity.VerificationIssue;
import com.invoiceguard.enums.AuditAction;
import com.invoiceguard.enums.IssueType;
import com.invoiceguard.enums.ReviewStatus;
import com.invoiceguard.enums.VerificationStatus;
import com.invoiceguard.exception.InvoiceStateException;
import com.invoiceguard.exception.ResourceNotFoundException;
import com.invoiceguard.repository.AuditLogRepository;
import com.invoiceguard.repository.InvoiceItemRepository;
import com.invoiceguard.repository.InvoiceRepository;
import com.invoiceguard.repository.VerificationIssueRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

@Service
public class InvoiceExtractionPersistenceService {

    private static final String SYSTEM_ACTOR = "SYSTEM";
    private static final String SUPERSEDED_REASON = "Re-extraction executed";

    private static final Set<IssueType> EXTRACTION_ISSUE_TYPES = EnumSet.of(
            IssueType.MISSING_REQUIRED_FIELD,
            IssueType.UNCERTAIN_EXTRACTION,
            IssueType.UNKNOWN_CURRENCY
    );

    @PersistenceContext
    private EntityManager entityManager;

    private final InvoiceRepository invoiceRepository;
    private final InvoiceItemRepository invoiceItemRepository;
    private final VerificationIssueRepository verificationIssueRepository;
    private final AuditLogRepository auditLogRepository;

    public InvoiceExtractionPersistenceService(
            InvoiceRepository invoiceRepository,
            InvoiceItemRepository invoiceItemRepository,
            VerificationIssueRepository verificationIssueRepository,
            AuditLogRepository auditLogRepository
    ) {
        this.invoiceRepository = invoiceRepository;
        this.invoiceItemRepository = invoiceItemRepository;
        this.verificationIssueRepository = verificationIssueRepository;
        this.auditLogRepository = auditLogRepository;
    }

    @Transactional(readOnly = true)
    public InvoiceDocumentRef loadActiveDocumentRef(Long invoiceId) {
        Invoice invoice = invoiceRepository.findById(invoiceId)
                .orElseThrow(() -> new ResourceNotFoundException("Invoice " + invoiceId + " was not found."));
        ensureExtractableState(invoice);
        return new InvoiceDocumentRef(
                invoice.getId(),
                invoice.getStoredFilePath(),
                invoice.getContentType(),
                invoice.getVersion()
        );
    }

    @Transactional
    public InvoiceExtractionResponse applyExtractionResult(
            Long invoiceId,
            Long expectedVersion,
            ExtractionResponseParser.ParsedExtraction parsed,
            String normalizedVendorName,
            String normalizedInvoiceNumber,
            String extractionMode
    ) {
        Invoice invoice = invoiceRepository.findById(invoiceId)
                .orElseThrow(() -> new ResourceNotFoundException("Invoice " + invoiceId + " was not found."));
        ensureExtractableState(invoice);
        if (expectedVersion != null && !Objects.equals(invoice.getVersion(), expectedVersion)) {
            throw new InvoiceStateException(
                    "CONCURRENT_EXTRACTION_CONFLICT",
                    "Invoice " + invoiceId + " was modified concurrently while extraction was in progress."
            );
        }

        VerificationStatus previousVerificationStatus = invoice.getVerificationStatus();
        ReviewStatus previousReviewStatus = invoice.getReviewStatus();

        boolean hasUncertain = parsed.issues().stream()
                .anyMatch(i -> i.issueType() == IssueType.UNCERTAIN_EXTRACTION);
        boolean hasMissingOrUnknownCurrency = parsed.issues().stream()
                .anyMatch(i -> i.blocksApproval()
                        && (i.issueType() == IssueType.MISSING_REQUIRED_FIELD || i.issueType() == IssueType.UNKNOWN_CURRENCY));

        VerificationStatus nextVerificationStatus;
        ReviewStatus nextReviewStatus;
        if (hasUncertain) {
            nextVerificationStatus = VerificationStatus.UNCERTAIN_EXTRACTION;
            nextReviewStatus = preserveRejectedOrUse(previousReviewStatus, ReviewStatus.REQUIRES_ATTENTION);
        } else if (hasMissingOrUnknownCurrency) {
            nextVerificationStatus = VerificationStatus.MISSING_INFORMATION;
            nextReviewStatus = preserveRejectedOrUse(previousReviewStatus, ReviewStatus.REQUIRES_ATTENTION);
        } else {
            nextVerificationStatus = VerificationStatus.EXTRACTED;
            nextReviewStatus = preserveRejectedOrUse(previousReviewStatus, ReviewStatus.PENDING_REVIEW);
        }

        invoice.applyExtraction(
                parsed.vendorName(),
                normalizedVendorName,
                parsed.invoiceNumber(),
                normalizedInvoiceNumber,
                parsed.invoiceDate(),
                parsed.dueDate(),
                parsed.currency(),
                parsed.subtotal(),
                parsed.taxAmount(),
                parsed.grandTotal()
        );
        invoice.updateStatuses(nextVerificationStatus, nextReviewStatus);

        // Enforce optimistic @Version check and increment before mutating child items/issues
        // so simultaneous extractions fail cleanly without deadlocking on invoice_items.
        entityManager.lock(invoice, LockModeType.OPTIMISTIC_FORCE_INCREMENT);
        Invoice saved = invoiceRepository.saveAndFlush(invoice);

        invoiceItemRepository.deleteByInvoiceId(invoiceId);
        List<InvoiceItem> items = parsed.lineItems().stream()
                .map(line -> new InvoiceItem(
                        saved,
                        line.lineNumber(),
                        line.description(),
                        line.quantity(),
                        line.unitPrice(),
                        line.lineTotal()
                ))
                .toList();
        if (!items.isEmpty()) {
            invoiceItemRepository.saveAll(items);
        }

        // Preserve all historical resolved=true issues.
        // Supersede stale unresolved verification issues (from an earlier /verify run),
        // and avoid duplicating unresolved extraction issues on repeated retries.
        Instant now = Instant.now();
        List<VerificationIssue> existingIssues = verificationIssueRepository.findByInvoiceIdOrderByCreatedAtAsc(invoiceId);
        List<VerificationIssue> unresolvedExisting = existingIssues.stream()
                .filter(issue -> !issue.isResolved())
                .toList();

        List<VerificationIssue> keptUnresolvedExtractionIssues = new ArrayList<>();
        List<VerificationIssue> supersededIssues = new ArrayList<>();

        for (VerificationIssue openIssue : unresolvedExisting) {
            boolean isExtractionIssue = EXTRACTION_ISSUE_TYPES.contains(openIssue.getIssueType());
            boolean stillPresentInCurrentExtraction = isExtractionIssue && parsed.issues().stream().anyMatch(spec ->
                    Objects.equals(spec.fieldName(), openIssue.getFieldName())
                            && spec.issueType() == openIssue.getIssueType()
                            && Objects.equals(spec.message(), openIssue.getMessage())
            );
            if (stillPresentInCurrentExtraction) {
                keptUnresolvedExtractionIssues.add(openIssue);
            } else {
                openIssue.supersede(now, SUPERSEDED_REASON);
                supersededIssues.add(openIssue);
            }
        }

        List<VerificationIssue> newIssues = new ArrayList<>();
        for (ExtractionResponseParser.ExtractionIssueSpec spec : parsed.issues()) {
            boolean alreadyOpen = keptUnresolvedExtractionIssues.stream().anyMatch(open ->
                    Objects.equals(open.getFieldName(), spec.fieldName())
                            && open.getIssueType() == spec.issueType()
                            && Objects.equals(open.getMessage(), spec.message())
            );
            if (!alreadyOpen) {
                newIssues.add(VerificationIssue.create(
                        saved,
                        spec.fieldName(),
                        spec.issueType(),
                        spec.severity(),
                        spec.message(),
                        spec.blocksApproval()
                ));
            }
        }

        if (!supersededIssues.isEmpty()) {
            verificationIssueRepository.saveAll(supersededIssues);
        }
        if (!newIssues.isEmpty()) {
            verificationIssueRepository.saveAll(newIssues);
        }

        int activeIssueCount = keptUnresolvedExtractionIssues.size() + newIssues.size();
        auditLogRepository.save(AuditLog.record(
                saved,
                AuditAction.EXTRACTED,
                "verificationStatus=" + previousVerificationStatus + ", reviewStatus=" + previousReviewStatus,
                "verificationStatus=" + nextVerificationStatus
                        + ", reviewStatus=" + nextReviewStatus
                        + ", mode=" + extractionMode
                        + ", items=" + items.size()
                        + ", openIssues=" + activeIssueCount
                        + ", supersededIssues=" + supersededIssues.size(),
                SYSTEM_ACTOR
        ));

        return new InvoiceExtractionResponse(
                saved.getId(),
                saved.getVerificationStatus(),
                saved.getReviewStatus(),
                saved.getVendorName(),
                saved.getInvoiceNumber(),
                saved.getInvoiceDate(),
                saved.getDueDate(),
                saved.getCurrency(),
                saved.getSubtotal(),
                saved.getTaxAmount(),
                saved.getGrandTotal(),
                items.size(),
                activeIssueCount,
                extractionMode,
                "AI confidence metadata is informational only; Java verification (/verify) must still pass before approval.",
                parsed.uncertainFields()
        );
    }

    @Transactional
    public void recordExtractionFailure(Long invoiceId, String failureCode, String reason) {
        invoiceRepository.findById(invoiceId).ifPresent(invoice -> {
            if (invoice.isArchived() || invoice.getReviewStatus() == ReviewStatus.APPROVED) {
                return;
            }
            VerificationStatus previousVerification = invoice.getVerificationStatus();
            ReviewStatus previousReview = invoice.getReviewStatus();

            if (hasSuccessfulExtractionSnapshot(previousVerification)) {
                // Preserve last successful extraction data, items, and verification state;
                // record failed re-extraction attempt separately in append-only audit history.
                auditLogRepository.save(AuditLog.record(
                        invoice,
                        AuditAction.EXTRACTION_FAILED,
                        "verificationStatus=" + previousVerification + ", reviewStatus=" + previousReview,
                        "reExtractionFailed=true, snapshotPreserved=true, errorCode=" + failureCode + ", reason=" + reason,
                        SYSTEM_ACTOR
                ));
                return;
            }

            ReviewStatus nextReview = preserveRejectedOrUse(previousReview, ReviewStatus.REQUIRES_ATTENTION);
            invoice.updateStatuses(VerificationStatus.EXTRACTION_FAILED, nextReview);
            Invoice saved = invoiceRepository.saveAndFlush(invoice);
            auditLogRepository.save(AuditLog.record(
                    saved,
                    AuditAction.EXTRACTION_FAILED,
                    "verificationStatus=" + previousVerification + ", reviewStatus=" + previousReview,
                    "verificationStatus=" + VerificationStatus.EXTRACTION_FAILED
                            + ", reviewStatus=" + nextReview
                            + ", code=" + failureCode
                            + ", reason=" + reason,
                    SYSTEM_ACTOR
            ));
        });
    }

    private void ensureExtractableState(Invoice invoice) {
        if (invoice.isArchived()) {
            throw new InvoiceStateException("INVOICE_ARCHIVED", "Archived invoice " + invoice.getId() + " cannot be extracted.");
        }
        if (invoice.getReviewStatus() == ReviewStatus.APPROVED) {
            throw new InvoiceStateException(
                    "INVOICE_ALREADY_APPROVED",
                    "Approved invoice " + invoice.getId() + " cannot be re-extracted."
            );
        }
    }

    private boolean hasSuccessfulExtractionSnapshot(VerificationStatus status) {
        return status != VerificationStatus.PENDING_EXTRACTION
                && status != VerificationStatus.EXTRACTION_FAILED;
    }

    private ReviewStatus preserveRejectedOrUse(ReviewStatus current, ReviewStatus defaultNext) {
        return current == ReviewStatus.REJECTED ? ReviewStatus.REJECTED : defaultNext;
    }

    public record InvoiceDocumentRef(
            Long invoiceId,
            String storedFilePath,
            String contentType,
            Long version
    ) {
    }
}
