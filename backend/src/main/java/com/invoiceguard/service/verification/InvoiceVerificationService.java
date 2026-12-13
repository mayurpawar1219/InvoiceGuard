package com.invoiceguard.service.verification;

import com.invoiceguard.dto.response.ApprovalReadinessResponse;
import com.invoiceguard.dto.response.InvoiceVerificationResponse;
import com.invoiceguard.dto.response.PotentialDuplicateReference;
import com.invoiceguard.dto.response.VerificationCheckResult;
import com.invoiceguard.dto.response.VerificationIssueResponse;
import com.invoiceguard.entity.AuditLog;
import com.invoiceguard.entity.Invoice;
import com.invoiceguard.entity.InvoiceItem;
import com.invoiceguard.entity.VerificationIssue;
import com.invoiceguard.enums.AuditAction;
import com.invoiceguard.enums.IssueSeverity;
import com.invoiceguard.enums.IssueType;
import com.invoiceguard.enums.ReviewStatus;
import com.invoiceguard.enums.VerificationStatus;
import com.invoiceguard.exception.InvoiceStateException;
import com.invoiceguard.exception.ResourceNotFoundException;
import com.invoiceguard.repository.AuditLogRepository;
import com.invoiceguard.repository.InvoiceItemRepository;
import com.invoiceguard.repository.InvoiceRepository;
import com.invoiceguard.repository.VerificationIssueRepository;
import com.invoiceguard.service.duplicate.PotentialDuplicateDetectionService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Service
public class InvoiceVerificationService {

    private static final Logger log = LoggerFactory.getLogger(InvoiceVerificationService.class);
    private static final String SYSTEM_ACTOR = "SYSTEM";
    private static final Pattern DUPLICATE_ID_PATTERN = Pattern.compile("#(\\d+)");
    private static final Pattern LINE_ITEM_FIELD_PATTERN = Pattern.compile("^lineItems\\[(\\d+)]");
    private static final String SUPERSEDED_MARKER = "[Superseded:";

    private static final Set<IssueType> AUTOMATED_VERIFICATION_ISSUE_TYPES = EnumSet.of(
            IssueType.ARITHMETIC_MISMATCH,
            IssueType.TAX_MISMATCH,
            IssueType.MISSING_REQUIRED_FIELD,
            IssueType.POTENTIAL_DUPLICATE,
            IssueType.INVALID_DATE_RANGE,
            IssueType.NEGATIVE_OR_ZERO_AMOUNT,
            IssueType.UNKNOWN_CURRENCY
    );

    private final InvoiceRepository invoiceRepository;
    private final InvoiceItemRepository invoiceItemRepository;
    private final VerificationIssueRepository verificationIssueRepository;
    private final AuditLogRepository auditLogRepository;
    private final FinancialVerificationService financialVerificationService;
    private final PotentialDuplicateDetectionService duplicateDetectionService;

    public InvoiceVerificationService(
            InvoiceRepository invoiceRepository,
            InvoiceItemRepository invoiceItemRepository,
            VerificationIssueRepository verificationIssueRepository,
            AuditLogRepository auditLogRepository,
            FinancialVerificationService financialVerificationService,
            PotentialDuplicateDetectionService duplicateDetectionService
    ) {
        this.invoiceRepository = invoiceRepository;
        this.invoiceItemRepository = invoiceItemRepository;
        this.verificationIssueRepository = verificationIssueRepository;
        this.auditLogRepository = auditLogRepository;
        this.financialVerificationService = financialVerificationService;
        this.duplicateDetectionService = duplicateDetectionService;
    }

    @Transactional
    public InvoiceVerificationResponse verify(Long invoiceId) {
        Invoice invoice = invoiceRepository.findById(invoiceId)
                .orElseThrow(() -> new ResourceNotFoundException("Invoice " + invoiceId + " was not found."));
        if (invoice.isArchived()) {
            throw new InvoiceStateException("INVOICE_ARCHIVED", "Archived invoice " + invoiceId + " cannot be verified.");
        }
        if (invoice.getReviewStatus() == ReviewStatus.APPROVED) {
            throw new InvoiceStateException(
                    "INVOICE_ALREADY_APPROVED",
                    "Approved invoice " + invoiceId + " cannot be re-verified without an explicit audited reopen workflow."
            );
        }

        return verifyInternal(invoice);
    }

    /**
     * Transactional verification entrypoint intended for both POST /verify and future Phase 7
     * human-approval commands, ensuring financial and duplicate checks re-run within the same
     * transaction immediately before transitioning ReviewStatus to APPROVED.
     */
    @Transactional
    public InvoiceVerificationResponse verifyInsideApprovalTransaction(Invoice invoice) {
        if (invoice.isArchived()) {
            throw new InvoiceStateException("INVOICE_ARCHIVED", "Archived invoice " + invoice.getId() + " cannot be verified.");
        }
        return verifyInternal(invoice);
    }

    /**
     * Recomputes verification and review statuses deterministically from currently unresolved
     * issues after a human issue resolution without deleting/re-inserting warning history.
     */
    @Transactional
    public Invoice recalculateStatusesAfterIssueResolution(Invoice invoice) {
        List<VerificationIssue> unresolved = verificationIssueRepository
                .findByInvoiceIdOrderByCreatedAtAsc(invoice.getId())
                .stream()
                .filter(issue -> !issue.isResolved())
                .toList();
        boolean noBlocking = unresolved.stream().noneMatch(VerificationIssue::isBlocksApproval);
        VerificationStatus nextVerification = resolveVerificationStatus(unresolved);
        ReviewStatus nextReview = resolveNextReviewStatus(invoice.getReviewStatus(), noBlocking);
        invoice.updateStatuses(nextVerification, nextReview);
        return invoiceRepository.saveAndFlush(invoice);
    }

    private InvoiceVerificationResponse verifyInternal(Invoice invoice) {
        Long invoiceId = invoice.getId();
        List<InvoiceItem> items = invoiceItemRepository.findByInvoiceIdOrderByLineNumberAsc(invoiceId);
        List<VerificationIssue> preExistingIssues = verificationIssueRepository.findByInvoiceIdOrderByCreatedAtAsc(invoiceId);
        Set<Integer> uncertainLineNumbers = extractUncertainLineNumbers(preExistingIssues, items);

        FinancialVerificationService.FinancialVerificationOutcome financialOutcome =
                financialVerificationService.verify(invoice, items, uncertainLineNumbers);
        List<PotentialDuplicateReference> allPotentialDuplicates =
                duplicateDetectionService.findPotentialDuplicates(invoice);

        Set<Long> humanResolvedDuplicateIds = extractHumanResolvedDuplicateIds(preExistingIssues);

        List<PotentialDuplicateReference> unresolvedDuplicateCandidates = allPotentialDuplicates.stream()
                .filter(candidate -> !humanResolvedDuplicateIds.contains(candidate.invoiceId()))
                .toList();

        List<VerificationCheckResult> passedChecks = new ArrayList<>(financialOutcome.passedChecks());
        List<VerificationCheckResult> failedChecks = new ArrayList<>(financialOutcome.failedChecks());
        List<VerificationCheckResult> warnings = new ArrayList<>(financialOutcome.warnings());
        List<VerificationCheckResult> notVerifiableChecks = new ArrayList<>(financialOutcome.notVerifiableChecks());

        verificationIssueRepository.deleteUnresolvedByInvoiceIdAndIssueTypes(invoiceId, AUTOMATED_VERIFICATION_ISSUE_TYPES);

        // Reload managed Invoice after clearAutomatically=true bulk delete so JPA does not merge a stale detached entity.
        Invoice managedInvoice = invoiceRepository.findById(invoiceId)
                .orElseThrow(() -> new ResourceNotFoundException("Invoice " + invoiceId + " was not found."));

        List<VerificationIssue> issuesToPersist = financialOutcome.issues().stream()
                .map(draft -> VerificationIssue.create(
                        managedInvoice,
                        draft.fieldName(),
                        draft.issueType(),
                        draft.severity(),
                        draft.message(),
                        draft.blocksApproval()
                ))
                .collect(Collectors.toCollection(ArrayList::new));

        if (!unresolvedDuplicateCandidates.isEmpty()) {
            String duplicateIds = unresolvedDuplicateCandidates.stream()
                    .map(ref -> "#" + ref.invoiceId() + " (" + ref.originalFileName() + ")")
                    .collect(Collectors.joining(", "));
            String duplicateMessage = "Potential business duplicate matching active invoice(s): " + duplicateIds + ".";
            failedChecks.add(VerificationCheckResult.failed("POTENTIAL_DUPLICATE_CHECK", duplicateMessage));
            issuesToPersist.add(VerificationIssue.create(
                    managedInvoice,
                    "invoiceNumber",
                    IssueType.POTENTIAL_DUPLICATE,
                    IssueSeverity.CRITICAL,
                    duplicateMessage,
                    true
            ));
        } else if (!allPotentialDuplicates.isEmpty()) {
            passedChecks.add(VerificationCheckResult.passed("POTENTIAL_DUPLICATE_CHECK",
                    "All matching active invoice candidate(s) were previously resolved by human review."));
        } else {
            passedChecks.add(VerificationCheckResult.passed("POTENTIAL_DUPLICATE_CHECK",
                    "No active invoice shares the normalized vendor name and invoice number."));
        }

        if (!issuesToPersist.isEmpty()) {
            verificationIssueRepository.saveAllAndFlush(issuesToPersist);
        }

        List<VerificationIssue> allIssues = verificationIssueRepository.findByInvoiceIdOrderByCreatedAtAsc(invoiceId);
        List<VerificationIssue> unresolvedIssues = allIssues.stream()
                .filter(issue -> !issue.isResolved())
                .toList();
        List<VerificationIssueResponse> blockingIssues = unresolvedIssues.stream()
                .filter(VerificationIssue::isBlocksApproval)
                .map(VerificationIssueResponse::from)
                .toList();

        VerificationStatus nextVerificationStatus = resolveVerificationStatus(unresolvedIssues);
        ReviewStatus previousReviewStatus = managedInvoice.getReviewStatus();
        ReviewStatus nextReviewStatus = resolveNextReviewStatus(previousReviewStatus, blockingIssues.isEmpty());

        VerificationStatus previousVerificationStatus = managedInvoice.getVerificationStatus();
        managedInvoice.updateStatuses(nextVerificationStatus, nextReviewStatus);
        Invoice saved = invoiceRepository.saveAndFlush(managedInvoice);

        Instant verifiedAt = Instant.now();
        auditLogRepository.save(AuditLog.record(
                saved,
                AuditAction.VERIFIED,
                "verificationStatus=" + previousVerificationStatus + ", reviewStatus=" + previousReviewStatus,
                "verificationStatus=" + nextVerificationStatus
                        + ", reviewStatus=" + nextReviewStatus
                        + ", blockingIssues=" + blockingIssues.size()
                        + ", unresolvedDuplicates=" + unresolvedDuplicateCandidates.size(),
                SYSTEM_ACTOR
        ));

        log.info("Verified invoice id={}, status={}, reviewStatus={}, blockingIssues={}, unresolvedDuplicates={}",
                invoiceId, nextVerificationStatus, nextReviewStatus, blockingIssues.size(), unresolvedDuplicateCandidates.size());

        boolean readyForApproval = saved.getReviewStatus() != ReviewStatus.REJECTED
                && saved.getReviewStatus() != ReviewStatus.APPROVED
                && nextVerificationStatus == VerificationStatus.VALID
                && blockingIssues.isEmpty();

        return new InvoiceVerificationResponse(
                saved.getId(),
                saved.getVerificationStatus(),
                saved.getReviewStatus(),
                readyForApproval,
                List.copyOf(passedChecks),
                List.copyOf(failedChecks),
                List.copyOf(warnings),
                List.copyOf(notVerifiableChecks),
                blockingIssues,
                unresolvedDuplicateCandidates,
                verifiedAt
        );
    }

    @Transactional(readOnly = true)
    public ApprovalReadinessResponse getApprovalReadiness(Long invoiceId) {
        Invoice invoice = invoiceRepository.findById(invoiceId)
                .orElseThrow(() -> new ResourceNotFoundException("Invoice " + invoiceId + " was not found."));

        List<InvoiceItem> items = invoiceItemRepository.findByInvoiceIdOrderByLineNumberAsc(invoiceId);
        List<VerificationIssue> allIssues = verificationIssueRepository.findByInvoiceIdOrderByCreatedAtAsc(invoiceId);
        List<VerificationIssueResponse> blockingIssues = allIssues.stream()
                .filter(issue -> !issue.isResolved() && issue.isBlocksApproval())
                .map(VerificationIssueResponse::from)
                .toList();

        Set<Integer> uncertainLines = extractUncertainLineNumbers(allIssues, items);
        List<String> unverifiedLineDetails = describeUnverifiedLineItems(invoice, items, uncertainLines);

        // Execute live duplicate detection so readiness never relies on stale VALID results.
        List<PotentialDuplicateReference> liveDuplicates = duplicateDetectionService.findPotentialDuplicates(invoice);
        Set<Long> humanResolvedDuplicateIds = extractHumanResolvedDuplicateIds(allIssues);
        List<PotentialDuplicateReference> unresolvedLiveDuplicates = liveDuplicates.stream()
                .filter(candidate -> !humanResolvedDuplicateIds.contains(candidate.invoiceId()))
                .toList();

        Set<Long> alreadyFlaggedDuplicateIds = extractOpenDuplicateIds(allIssues);
        List<PotentialDuplicateReference> unflaggedLiveDuplicates = unresolvedLiveDuplicates.stream()
                .filter(candidate -> !alreadyFlaggedDuplicateIds.contains(candidate.invoiceId()))
                .toList();
        boolean staleDuplicateDetected = !unflaggedLiveDuplicates.isEmpty();

        boolean hasBlockingIssues = !blockingIssues.isEmpty();
        boolean isRejected = invoice.getReviewStatus() == ReviewStatus.REJECTED;
        boolean isApproved = invoice.getReviewStatus() == ReviewStatus.APPROVED;
        boolean readyForApproval = !invoice.isArchived()
                && !isRejected
                && !isApproved
                && !hasBlockingIssues
                && !staleDuplicateDetected
                && invoice.getVerificationStatus() == VerificationStatus.VALID;

        String summary;
        if (invoice.isArchived()) {
            summary = "Invoice is archived and cannot be approved.";
        } else if (isApproved) {
            summary = "Invoice has already been approved and does not require re-approval.";
        } else if (isRejected) {
            summary = "Invoice has been rejected and cannot be approved.";
        } else if (staleDuplicateDetected) {
            String candidateIds = unflaggedLiveDuplicates.stream()
                    .map(ref -> "#" + ref.invoiceId())
                    .collect(Collectors.joining(", "));
            summary = "Verification is stale: new potential duplicate candidate(s) detected ("
                    + candidateIds + "). Re-run verification before approval.";
        } else if (hasBlockingIssues) {
            summary = "Invoice has " + blockingIssues.size() + " unresolved blocking verification issue(s).";
        } else if (invoice.getVerificationStatus() != VerificationStatus.VALID) {
            summary = "Invoice verification status is " + invoice.getVerificationStatus() + "; run verification first.";
        } else if (!unverifiedLineDetails.isEmpty()) {
            summary = "Invoice passed verification with zero unresolved blocking issues ("
                    + unverifiedLineDetails.size()
                    + " unverified line item(s) flagged for reviewer awareness) and is ready for human approval.";
        } else {
            summary = "Invoice passed verification with zero unresolved blocking issues and is ready for human approval.";
        }

        return new ApprovalReadinessResponse(
                invoice.getId(),
                invoice.isArchived(),
                invoice.getVerificationStatus(),
                invoice.getReviewStatus(),
                hasBlockingIssues,
                blockingIssues.size(),
                unverifiedLineDetails.size(),
                unverifiedLineDetails,
                staleDuplicateDetected,
                readyForApproval,
                summary,
                blockingIssues
        );
    }

    private Set<Integer> extractUncertainLineNumbers(List<VerificationIssue> issues, List<InvoiceItem> items) {
        boolean globalLineUncertainty = issues.stream()
                .anyMatch(issue -> !issue.isResolved()
                        && issue.getIssueType() == IssueType.UNCERTAIN_EXTRACTION
                        && "lineItems".equals(issue.getFieldName()));
        if (globalLineUncertainty) {
            return items.stream().map(InvoiceItem::getLineNumber).collect(Collectors.toSet());
        }
        Set<Integer> uncertainLines = new HashSet<>();
        for (VerificationIssue issue : issues) {
            if (!issue.isResolved()
                    && issue.getIssueType() == IssueType.UNCERTAIN_EXTRACTION
                    && issue.getFieldName() != null) {
                Matcher matcher = LINE_ITEM_FIELD_PATTERN.matcher(issue.getFieldName());
                if (matcher.find()) {
                    uncertainLines.add(Integer.parseInt(matcher.group(1)));
                }
            }
        }
        return uncertainLines;
    }

    private List<String> describeUnverifiedLineItems(
            Invoice invoice,
            List<InvoiceItem> items,
            Set<Integer> uncertainLines
    ) {
        if (items.isEmpty()) {
            if (invoice.getVerificationStatus() == VerificationStatus.PENDING_EXTRACTION) {
                return List.of();
            }
            return List.of("No line items extracted; line-item arithmetic not verified");
        }
        List<String> details = new ArrayList<>();
        for (InvoiceItem item : items) {
            if (item.getLineTotal() == null) {
                details.add("Line " + item.getLineNumber() + ": missing lineTotal");
            } else if (item.getQuantity() == null && item.getUnitPrice() == null) {
                if (item.getDescription() == null || item.getDescription().isBlank()) {
                    details.add("Line " + item.getLineNumber() + ": missing description, quantity, and unitPrice");
                } else if (uncertainLines.contains(item.getLineNumber())) {
                    details.add("Line " + item.getLineNumber() + " ('" + item.getDescription()
                            + "'): uncertain or incomplete unit extraction");
                } else {
                    details.add("Line " + item.getLineNumber() + " ('" + item.getDescription()
                            + "'): unverified lump-sum (omitted quantity and unitPrice)");
                }
            } else if (item.getQuantity() == null || item.getUnitPrice() == null) {
                String missing = item.getQuantity() == null ? "quantity" : "unitPrice";
                details.add("Line " + item.getLineNumber() + ": missing " + missing);
            }
        }
        return List.copyOf(details);
    }

    private Set<Long> extractOpenDuplicateIds(List<VerificationIssue> issues) {
        Set<Long> openIds = new HashSet<>();
        for (VerificationIssue issue : issues) {
            if (issue.getIssueType() == IssueType.POTENTIAL_DUPLICATE && !issue.isResolved()) {
                Matcher matcher = DUPLICATE_ID_PATTERN.matcher(issue.getMessage() == null ? "" : issue.getMessage());
                while (matcher.find()) {
                    openIds.add(Long.parseLong(matcher.group(1)));
                }
            }
        }
        return openIds;
    }

    private Set<Long> extractHumanResolvedDuplicateIds(List<VerificationIssue> issues) {
        Set<Long> resolvedIds = new HashSet<>();
        for (VerificationIssue issue : issues) {
            if (issue.getIssueType() == IssueType.POTENTIAL_DUPLICATE
                    && issue.isResolved()
                    && (issue.getMessage() == null || !issue.getMessage().contains(SUPERSEDED_MARKER))) {
                Matcher matcher = DUPLICATE_ID_PATTERN.matcher(issue.getMessage() == null ? "" : issue.getMessage());
                while (matcher.find()) {
                    resolvedIds.add(Long.parseLong(matcher.group(1)));
                }
            }
        }
        return resolvedIds;
    }

    private ReviewStatus resolveNextReviewStatus(ReviewStatus current, boolean noBlockingIssues) {
        if (current == ReviewStatus.REJECTED || current == ReviewStatus.APPROVED) {
            return current;
        }
        return noBlockingIssues ? ReviewStatus.PENDING_REVIEW : ReviewStatus.REQUIRES_ATTENTION;
    }

    private VerificationStatus resolveVerificationStatus(List<VerificationIssue> unresolvedIssues) {
        boolean hasPotentialDuplicate = unresolvedIssues.stream()
                .anyMatch(i -> i.getIssueType() == IssueType.POTENTIAL_DUPLICATE);
        if (hasPotentialDuplicate) {
            return VerificationStatus.POTENTIAL_DUPLICATE;
        }

        boolean hasValidationFailure = unresolvedIssues.stream()
                .anyMatch(i -> i.isBlocksApproval() && (
                        i.getIssueType() == IssueType.ARITHMETIC_MISMATCH
                                || i.getIssueType() == IssueType.TAX_MISMATCH
                                || i.getIssueType() == IssueType.INVALID_DATE_RANGE
                                || i.getIssueType() == IssueType.NEGATIVE_OR_ZERO_AMOUNT
                ));
        if (hasValidationFailure) {
            return VerificationStatus.VALIDATION_FAILED;
        }

        boolean hasUncertainExtraction = unresolvedIssues.stream()
                .anyMatch(i -> i.getIssueType() == IssueType.UNCERTAIN_EXTRACTION);
        if (hasUncertainExtraction) {
            return VerificationStatus.UNCERTAIN_EXTRACTION;
        }

        boolean hasMissingInfo = unresolvedIssues.stream()
                .anyMatch(i -> i.isBlocksApproval() && (
                        i.getIssueType() == IssueType.MISSING_REQUIRED_FIELD
                                || i.getIssueType() == IssueType.UNKNOWN_CURRENCY
                ));
        if (hasMissingInfo) {
            return VerificationStatus.MISSING_INFORMATION;
        }

        return VerificationStatus.VALID;
    }
}
