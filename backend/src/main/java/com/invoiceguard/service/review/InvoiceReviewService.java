package com.invoiceguard.service.review;

import com.invoiceguard.dto.request.ApproveInvoiceRequest;
import com.invoiceguard.dto.request.InvoiceCorrectionRequest;
import com.invoiceguard.dto.request.LineItemCorrectionRequest;
import com.invoiceguard.dto.request.RejectInvoiceRequest;
import com.invoiceguard.dto.request.ResolveIssueRequest;
import com.invoiceguard.dto.response.InvoiceCorrectionResponse;
import com.invoiceguard.dto.response.InvoiceDetailResponse;
import com.invoiceguard.dto.response.InvoiceItemResponse;
import com.invoiceguard.dto.response.InvoiceReviewDecisionResponse;
import com.invoiceguard.dto.response.InvoiceVerificationResponse;
import com.invoiceguard.dto.response.VerificationIssueResponse;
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
import com.invoiceguard.exception.UnauthorizedOverrideException;
import com.invoiceguard.repository.AuditLogRepository;
import com.invoiceguard.repository.InvoiceItemRepository;
import com.invoiceguard.repository.InvoiceRepository;
import com.invoiceguard.repository.VerificationIssueRepository;
import com.invoiceguard.service.duplicate.InvoiceNormalizationService;
import com.invoiceguard.service.invoice.InvoiceService;
import com.invoiceguard.service.verification.InvoiceVerificationService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.PersistenceContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.Currency;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

@Service
public class InvoiceReviewService {

    private static final Logger log = LoggerFactory.getLogger(InvoiceReviewService.class);
    private static final String DEFAULT_UNAUTHENTICATED_ACTOR = "UNAUTHENTICATED_CLIENT";
    private static final String CLIENT_ACTOR_PREFIX = "UNAUTHENTICATED_CLIENT:";
    private static final int MAX_AUDIT_ACTOR_LENGTH = 120;

    @PersistenceContext
    private EntityManager entityManager;

    private final InvoiceRepository invoiceRepository;
    private final InvoiceItemRepository invoiceItemRepository;
    private final VerificationIssueRepository verificationIssueRepository;
    private final AuditLogRepository auditLogRepository;
    private final InvoiceNormalizationService normalizationService;
    private final InvoiceVerificationService verificationService;
    private final InvoiceService invoiceService;

    public InvoiceReviewService(
            InvoiceRepository invoiceRepository,
            InvoiceItemRepository invoiceItemRepository,
            VerificationIssueRepository verificationIssueRepository,
            AuditLogRepository auditLogRepository,
            InvoiceNormalizationService normalizationService,
            InvoiceVerificationService verificationService,
            InvoiceService invoiceService
    ) {
        this.invoiceRepository = invoiceRepository;
        this.invoiceItemRepository = invoiceItemRepository;
        this.verificationIssueRepository = verificationIssueRepository;
        this.auditLogRepository = auditLogRepository;
        this.normalizationService = normalizationService;
        this.verificationService = verificationService;
        this.invoiceService = invoiceService;
    }

    @Transactional
    public VerificationIssueResponse resolveIssue(Long invoiceId, Long issueId, ResolveIssueRequest request) {
        validatePositiveId(invoiceId, "Invoice ID");
        validatePositiveId(issueId, "Issue ID");

        Invoice invoice = findMutableInvoice(invoiceId, request.expectedVersion());
        VerificationIssue issue = verificationIssueRepository.findById(issueId)
                .filter(existing -> existing.getInvoice().getId().equals(invoiceId))
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Verification issue " + issueId + " for invoice " + invoiceId + " was not found."
                ));

        if (issue.isResolved()) {
            throw new InvoiceStateException(
                    "ISSUE_ALREADY_RESOLVED",
                    "Verification issue " + issueId + " has already been resolved."
            );
        }

        String actor = resolveActor(request.performedBy());
        String trimmedReason = request.reason().trim();
        VerificationStatus previousVerification = invoice.getVerificationStatus();
        ReviewStatus previousReview = invoice.getReviewStatus();

        entityManager.lock(invoice, LockModeType.OPTIMISTIC_FORCE_INCREMENT);
        Instant resolvedAt = Instant.now();
        issue.resolveWithReason(resolvedAt, trimmedReason);
        VerificationIssue savedIssue = verificationIssueRepository.saveAndFlush(issue);

        Invoice updatedInvoice = verificationService.recalculateStatusesAfterIssueResolution(invoice);

        auditLogRepository.save(AuditLog.record(
                updatedInvoice,
                AuditAction.ISSUE_RESOLVED,
                "issueId=" + savedIssue.getId()
                        + ", field=" + savedIssue.getFieldName()
                        + ", type=" + savedIssue.getIssueType()
                        + ", resolved=false"
                        + ", verificationStatus=" + previousVerification
                        + ", reviewStatus=" + previousReview,
                "issueId=" + savedIssue.getId()
                        + ", resolved=true"
                        + ", reason=" + trimmedReason
                        + ", verificationStatus=" + updatedInvoice.getVerificationStatus()
                        + ", reviewStatus=" + updatedInvoice.getReviewStatus(),
                actor
        ));

        log.info("Resolved verification issue id={} on invoice id={} by actor={}", issueId, invoiceId, actor);
        return VerificationIssueResponse.from(savedIssue);
    }

    @Transactional
    public InvoiceCorrectionResponse correctInvoice(Long invoiceId, InvoiceCorrectionRequest request) {
        validatePositiveId(invoiceId, "Invoice ID");
        Invoice invoice = findMutableInvoice(invoiceId, request.expectedVersion());

        String vendorName = trimToNull(request.vendorName());
        String invoiceNumber = trimToNull(request.invoiceNumber());
        String currency = normalizeAndValidateCurrency(request.currency());

        InvoiceNormalizationService.NormalizationResult vendorNorm =
                normalizationService.normalizeVendorNameChecked(vendorName);
        if (vendorNorm.exceedsMaxLength()) {
            throw new IllegalArgumentException("Normalized vendorName exceeds maximum length (" + vendorNorm.maxLength() + ").");
        }
        InvoiceNormalizationService.NormalizationResult numberNorm =
                normalizationService.normalizeInvoiceNumberChecked(invoiceNumber);
        if (numberNorm.exceedsMaxLength()) {
            throw new IllegalArgumentException("Normalized invoiceNumber exceeds maximum length (" + numberNorm.maxLength() + ").");
        }

        BigDecimal subtotal = scaleMonetaryValue(request.subtotal(), "subtotal");
        BigDecimal taxAmount = scaleMonetaryValue(request.taxAmount(), "taxAmount");
        BigDecimal grandTotal = scaleMonetaryValue(request.grandTotal(), "grandTotal");

        List<InvoiceItem> existingItems = invoiceItemRepository.findByInvoiceIdOrderByLineNumberAsc(invoiceId);
        List<InvoiceItem> replacementItems = buildReplacementItems(invoice, request.lineItems());

        String previousSnapshot = buildCorrectionSnapshot(
                invoice.getVendorName(),
                invoice.getInvoiceNumber(),
                invoice.getInvoiceDate(),
                invoice.getDueDate(),
                invoice.getCurrency(),
                invoice.getSubtotal(),
                invoice.getTaxAmount(),
                invoice.getGrandTotal(),
                existingItems.size(),
                invoice.getVerificationStatus(),
                invoice.getReviewStatus()
        );

        Set<String> correctedFields = collectCorrectedFieldNames(request);
        String actor = resolveActor(request.performedBy());

        entityManager.lock(invoice, LockModeType.OPTIMISTIC_FORCE_INCREMENT);
        invoice.applyExtraction(
                vendorName,
                vendorNorm.normalizedValue(),
                invoiceNumber,
                numberNorm.normalizedValue(),
                request.invoiceDate(),
                request.dueDate(),
                currency,
                subtotal,
                taxAmount,
                grandTotal
        );
        Invoice saved = invoiceRepository.saveAndFlush(invoice);

        if (replacementItems != null) {
            invoiceItemRepository.deleteByInvoiceId(invoiceId);
            if (!replacementItems.isEmpty()) {
                invoiceItemRepository.saveAll(replacementItems);
            }
        }

        supersedeUncertainIssuesOnCorrectedFields(invoiceId, correctedFields, request.lineItems() != null);

        int finalItemCount = replacementItems != null ? replacementItems.size() : existingItems.size();
        String newSnapshot = buildCorrectionSnapshot(
                saved.getVendorName(),
                saved.getInvoiceNumber(),
                saved.getInvoiceDate(),
                saved.getDueDate(),
                saved.getCurrency(),
                saved.getSubtotal(),
                saved.getTaxAmount(),
                saved.getGrandTotal(),
                finalItemCount,
                saved.getVerificationStatus(),
                saved.getReviewStatus()
        );
        String reasonNote = trimToNull(request.correctionReason());
        if (reasonNote != null) {
            newSnapshot = newSnapshot + ", reason=" + reasonNote;
        }

        auditLogRepository.save(AuditLog.record(
                saved,
                AuditAction.FIELD_UPDATED,
                previousSnapshot,
                newSnapshot,
                actor
        ));

        // Recalculate financial verification and potential duplicate detection immediately after corrections.
        InvoiceVerificationResponse verification = verificationService.verifyInsideApprovalTransaction(saved);
        InvoiceDetailResponse detail = invoiceService.getInvoice(invoiceId);
        List<InvoiceItemResponse> items = invoiceService.getInvoiceItems(invoiceId);

        log.info("Corrected invoice id={} by actor={}, nextVerification={}, nextReview={}",
                invoiceId, actor, verification.verificationStatus(), verification.reviewStatus());
        return new InvoiceCorrectionResponse(detail, items, verification);
    }

    @Transactional
    public InvoiceReviewDecisionResponse approveInvoice(Long invoiceId, ApproveInvoiceRequest request) {
        validatePositiveId(invoiceId, "Invoice ID");
        Invoice invoice = findMutableInvoice(invoiceId, request.expectedVersion());

        if (invoice.getVerificationStatus() == VerificationStatus.PENDING_EXTRACTION
                || invoice.getVerificationStatus() == VerificationStatus.EXTRACTION_FAILED) {
            throw new InvoiceStateException(
                    "INVOICE_NOT_EXTRACTED",
                    "Invoice " + invoiceId + " must complete extraction before approval."
            );
        }

        if (request.isOverrideRequested()) {
            // Fail closed: client-supplied approverRole and performedBy cannot authorize privileged overrides
            // until server-side authentication and supervisor RBAC are implemented.
            throw new UnauthorizedOverrideException(
                    "Privileged blocking-issue overrides are disabled until server-side authentication and supervisor RBAC are configured. Client-supplied roles are not trusted."
            );
        }

        VerificationStatus previousVerification = invoice.getVerificationStatus();
        ReviewStatus previousReview = invoice.getReviewStatus();

        // Re-run independent financial checks and live duplicate detection inside the approval transaction.
        InvoiceVerificationResponse verification = verificationService.verifyInsideApprovalTransaction(invoice);
        boolean hasBlockingProblems = !verification.blockingIssues().isEmpty()
                || verification.verificationStatus() != VerificationStatus.VALID;

        if (hasBlockingProblems) {
            throw new InvoiceStateException(
                    "APPROVAL_BLOCKED",
                    buildApprovalBlockedMessage(verification)
            );
        }

        Invoice managedInvoice = invoiceRepository.findById(invoiceId)
                .orElseThrow(() -> new ResourceNotFoundException("Invoice " + invoiceId + " was not found."));
        entityManager.lock(managedInvoice, LockModeType.OPTIMISTIC_FORCE_INCREMENT);
        managedInvoice.updateStatuses(verification.verificationStatus(), ReviewStatus.APPROVED);
        Invoice saved = invoiceRepository.saveAndFlush(managedInvoice);

        boolean overridden = false;
        AuditAction action = AuditAction.APPROVED;
        String actor = resolveActor(request.performedBy());
        String overrideJustification = trimToNull(request.overrideJustification());

        String noteSuffix = overrideJustification != null ? ", note=" + overrideJustification : "";

        auditLogRepository.save(AuditLog.record(
                saved,
                action,
                "verificationStatus=" + previousVerification + ", reviewStatus=" + previousReview,
                "verificationStatus=" + saved.getVerificationStatus()
                        + ", reviewStatus=" + saved.getReviewStatus()
                        + noteSuffix,
                actor
        ));

        Instant decidedAt = Instant.now();
        log.info("Approved invoice id={} (action={}, overridden={}) by actor={}", invoiceId, action, overridden, actor);

        return new InvoiceReviewDecisionResponse(
                saved.getId(),
                saved.getVerificationStatus(),
                saved.getReviewStatus(),
                saved.getVersion(),
                overridden,
                actor,
                overrideJustification,
                decidedAt
        );
    }

    @Transactional
    public InvoiceReviewDecisionResponse rejectInvoice(Long invoiceId, RejectInvoiceRequest request) {
        validatePositiveId(invoiceId, "Invoice ID");
        String reason = trimToNull(request.reason());
        if (reason == null) {
            throw new IllegalArgumentException("Rejection reason is required.");
        }

        Invoice invoice = findMutableInvoice(invoiceId, request.expectedVersion());
        VerificationStatus previousVerification = invoice.getVerificationStatus();
        ReviewStatus previousReview = invoice.getReviewStatus();
        String actor = resolveActor(request.performedBy());

        entityManager.lock(invoice, LockModeType.OPTIMISTIC_FORCE_INCREMENT);
        invoice.updateStatuses(previousVerification, ReviewStatus.REJECTED);
        Invoice saved = invoiceRepository.saveAndFlush(invoice);

        auditLogRepository.save(AuditLog.record(
                saved,
                AuditAction.REJECTED,
                "verificationStatus=" + previousVerification + ", reviewStatus=" + previousReview,
                "verificationStatus=" + saved.getVerificationStatus()
                        + ", reviewStatus=" + saved.getReviewStatus()
                        + ", reason=" + reason,
                actor
        ));

        Instant decidedAt = Instant.now();
        log.info("Rejected invoice id={} by actor={}", invoiceId, actor);

        return new InvoiceReviewDecisionResponse(
                saved.getId(),
                saved.getVerificationStatus(),
                saved.getReviewStatus(),
                saved.getVersion(),
                false,
                actor,
                reason,
                decidedAt
        );
    }

    private Invoice findMutableInvoice(Long invoiceId, Long expectedVersion) {
        Invoice invoice = invoiceRepository.findByIdWithWriteLock(invoiceId)
                .orElseThrow(() -> new ResourceNotFoundException("Invoice " + invoiceId + " was not found."));
        if (invoice.isArchived()) {
            throw new InvoiceStateException("INVOICE_ARCHIVED", "Archived invoice " + invoiceId + " cannot be modified.");
        }
        if (invoice.getReviewStatus() == ReviewStatus.APPROVED) {
            throw new InvoiceStateException(
                    "INVOICE_ALREADY_APPROVED",
                    "Approved invoice " + invoiceId + " cannot be modified."
            );
        }
        if (invoice.getReviewStatus() == ReviewStatus.REJECTED) {
            throw new InvoiceStateException(
                    "INVOICE_ALREADY_REJECTED",
                    "Rejected invoice " + invoiceId + " cannot be modified."
            );
        }
        if (expectedVersion != null && !Objects.equals(invoice.getVersion(), expectedVersion)) {
            throw new InvoiceStateException(
                    "CONCURRENT_MODIFICATION",
                    "Invoice " + invoiceId + " was modified concurrently. Please refresh and retry."
            );
        }
        return invoice;
    }

    private List<InvoiceItem> buildReplacementItems(Invoice invoice, List<LineItemCorrectionRequest> itemRequests) {
        if (itemRequests == null) {
            return null;
        }
        Set<Integer> seenLineNumbers = new HashSet<>();
        return itemRequests.stream()
                .map(req -> {
                    if (!seenLineNumbers.add(req.lineNumber())) {
                        throw new IllegalArgumentException("Duplicate lineNumber " + req.lineNumber() + " in lineItems.");
                    }
                    BigDecimal qty = scaleDecimal(req.quantity(), 4, "lineItems[" + req.lineNumber() + "].quantity");
                    BigDecimal unitPrice = scaleDecimal(req.unitPrice(), 4, "lineItems[" + req.lineNumber() + "].unitPrice");
                    BigDecimal lineTotal = scaleDecimal(req.lineTotal(), 2, "lineItems[" + req.lineNumber() + "].lineTotal");
                    return new InvoiceItem(
                            invoice,
                            req.lineNumber(),
                            trimToNull(req.description()),
                            qty,
                            unitPrice,
                            lineTotal
                    );
                })
                .toList();
    }

    private void supersedeUncertainIssuesOnCorrectedFields(
            Long invoiceId,
            Set<String> correctedFields,
            boolean lineItemsCorrected
    ) {
        Instant now = Instant.now();
        List<VerificationIssue> openUncertain = verificationIssueRepository.findByInvoiceIdOrderByCreatedAtAsc(invoiceId)
                .stream()
                .filter(issue -> !issue.isResolved() && issue.getIssueType() == IssueType.UNCERTAIN_EXTRACTION)
                .toList();
        for (VerificationIssue issue : openUncertain) {
            String field = issue.getFieldName();
            boolean matchesHeader = field != null && correctedFields.contains(field);
            boolean matchesLines = lineItemsCorrected && field != null && field.startsWith("lineItems");
            if (matchesHeader || matchesLines) {
                issue.supersede(now, "Corrected by human review");
                verificationIssueRepository.save(issue);
            }
        }
    }

    private Set<String> collectCorrectedFieldNames(InvoiceCorrectionRequest request) {
        Set<String> fields = new HashSet<>();
        if (trimToNull(request.vendorName()) != null) {
            fields.add("vendorName");
            fields.add("normalizedVendorName");
        }
        if (trimToNull(request.invoiceNumber()) != null) {
            fields.add("invoiceNumber");
            fields.add("normalizedInvoiceNumber");
        }
        if (request.invoiceDate() != null) {
            fields.add("invoiceDate");
        }
        if (request.dueDate() != null) {
            fields.add("dueDate");
        }
        if (trimToNull(request.currency()) != null) {
            fields.add("currency");
        }
        if (request.subtotal() != null) {
            fields.add("subtotal");
        }
        if (request.taxAmount() != null) {
            fields.add("taxAmount");
        }
        if (request.grandTotal() != null) {
            fields.add("grandTotal");
        }
        return fields;
    }

    private String normalizeAndValidateCurrency(String rawCurrency) {
        String trimmed = trimToNull(rawCurrency);
        if (trimmed == null) {
            return null;
        }
        String upper = trimmed.toUpperCase(Locale.ROOT);
        if (!upper.matches("^[A-Z]{3}$")) {
            throw new IllegalArgumentException("Currency must be a valid 3-letter ISO-4217 code.");
        }
        try {
            Currency.getInstance(upper);
            return upper;
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Unrecognized ISO-4217 currency code: " + upper);
        }
    }

    private BigDecimal scaleMonetaryValue(BigDecimal value, String fieldName) {
        return scaleDecimal(value, 2, fieldName);
    }

    private BigDecimal scaleDecimal(BigDecimal value, int scale, String fieldName) {
        if (value == null) {
            return null;
        }
        BigDecimal normalized = value.stripTrailingZeros();
        if (normalized.scale() > scale) {
            throw new IllegalArgumentException(fieldName + " must have at most " + scale + " decimal places.");
        }
        return normalized.setScale(scale, RoundingMode.UNNECESSARY);
    }

    private String buildCorrectionSnapshot(
            String vendorName,
            String invoiceNumber,
            Object invoiceDate,
            Object dueDate,
            String currency,
            BigDecimal subtotal,
            BigDecimal taxAmount,
            BigDecimal grandTotal,
            int itemCount,
            VerificationStatus verificationStatus,
            ReviewStatus reviewStatus
    ) {
        return "vendor=" + vendorName
                + ", invoiceNo=" + invoiceNumber
                + ", invoiceDate=" + invoiceDate
                + ", dueDate=" + dueDate
                + ", currency=" + currency
                + ", subtotal=" + subtotal
                + ", tax=" + taxAmount
                + ", grandTotal=" + grandTotal
                + ", items=" + itemCount
                + ", verificationStatus=" + verificationStatus
                + ", reviewStatus=" + reviewStatus;
    }

    private String buildApprovalBlockedMessage(InvoiceVerificationResponse verification) {
        if (!verification.blockingIssues().isEmpty()) {
            String details = verification.blockingIssues().stream()
                    .limit(3)
                    .map(VerificationIssueResponse::message)
                    .collect(Collectors.joining("; "));
            return "Invoice cannot be approved due to unresolved blocking issue(s): " + details;
        }
        return "Invoice cannot be approved because verification status is " + verification.verificationStatus() + ".";
    }

    private String resolveActor(String suppliedActor) {
        String trimmed = trimToNull(suppliedActor);
        if (trimmed == null) {
            return DEFAULT_UNAUTHENTICATED_ACTOR;
        }
        StringBuilder sanitized = new StringBuilder(trimmed.length());
        for (int i = 0; i < trimmed.length(); i++) {
            char ch = trimmed.charAt(i);
            if (!Character.isISOControl(ch)) {
                sanitized.append(ch);
            }
        }
        String label = sanitized.toString().trim();
        if (label.isEmpty()) {
            return DEFAULT_UNAUTHENTICATED_ACTOR;
        }
        String combined = CLIENT_ACTOR_PREFIX + label;
        return combined.length() > MAX_AUDIT_ACTOR_LENGTH
                ? combined.substring(0, MAX_AUDIT_ACTOR_LENGTH)
                : combined;
    }

    private String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private void validatePositiveId(Long id, String label) {
        if (id == null || id <= 0) {
            throw new IllegalArgumentException(label + " must be a positive number.");
        }
    }
}