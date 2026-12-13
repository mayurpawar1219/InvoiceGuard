package com.invoiceguard.service.invoice;

import com.invoiceguard.dto.response.AuditLogResponse;
import com.invoiceguard.dto.response.InvoiceArchiveResponse;
import com.invoiceguard.dto.response.InvoiceDashboardStatsResponse;
import com.invoiceguard.dto.response.InvoiceDetailResponse;
import com.invoiceguard.dto.response.InvoiceItemResponse;
import com.invoiceguard.dto.response.InvoiceSummaryResponse;
import com.invoiceguard.dto.response.PagedResponse;
import com.invoiceguard.dto.response.VerificationIssueResponse;
import com.invoiceguard.entity.AuditLog;
import com.invoiceguard.entity.Invoice;
import com.invoiceguard.entity.VerificationIssue;
import com.invoiceguard.enums.AuditAction;
import com.invoiceguard.enums.ReviewStatus;
import com.invoiceguard.enums.VerificationStatus;
import com.invoiceguard.exception.InvoiceStateException;
import com.invoiceguard.exception.ResourceNotFoundException;
import com.invoiceguard.repository.AuditLogRepository;
import com.invoiceguard.repository.InvoiceItemRepository;
import com.invoiceguard.repository.InvoiceRepository;
import com.invoiceguard.repository.VerificationIssueRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.Resource;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Set;

@Service
public class InvoiceService {

    private static final Logger log = LoggerFactory.getLogger(InvoiceService.class);
    private static final int MAX_PAGE_SIZE = 100;
    private static final int MAX_SEARCH_QUERY_LENGTH = 120;
    private static final Set<String> ALLOWED_SORT_FIELDS = Set.of(
            "id", "createdAt", "updatedAt", "invoiceDate", "dueDate", "grandTotal", "vendorName"
    );

    private final InvoiceRepository invoiceRepository;
    private final InvoiceItemRepository invoiceItemRepository;
    private final VerificationIssueRepository verificationIssueRepository;
    private final AuditLogRepository auditLogRepository;
    private final DocumentStorageService documentStorageService;

    public InvoiceService(
            InvoiceRepository invoiceRepository,
            InvoiceItemRepository invoiceItemRepository,
            VerificationIssueRepository verificationIssueRepository,
            AuditLogRepository auditLogRepository,
            DocumentStorageService documentStorageService
    ) {
        this.invoiceRepository = invoiceRepository;
        this.invoiceItemRepository = invoiceItemRepository;
        this.verificationIssueRepository = verificationIssueRepository;
        this.auditLogRepository = auditLogRepository;
        this.documentStorageService = documentStorageService;
    }

    @Transactional(readOnly = true)
    public PagedResponse<InvoiceSummaryResponse> listInvoices(
            int page,
            int size,
            String sortBy,
            Sort.Direction direction,
            VerificationStatus verificationStatus,
            ReviewStatus reviewStatus,
            String query
    ) {
        if (page < 0) {
            throw new IllegalArgumentException("Page index must not be negative.");
        }
        if (size <= 0 || size > MAX_PAGE_SIZE) {
            throw new IllegalArgumentException("Page size must be between 1 and " + MAX_PAGE_SIZE + ".");
        }
        if (!ALLOWED_SORT_FIELDS.contains(sortBy)) {
            throw new IllegalArgumentException(
                    "Unsupported sortBy field '" + sortBy + "'. Allowed fields: " + ALLOWED_SORT_FIELDS
            );
        }
        Pageable pageable = PageRequest.of(page, size, Sort.by(direction, sortBy));
        String trimmedQuery = query != null && !query.isBlank() ? query.trim() : null;
        if (trimmedQuery != null && trimmedQuery.length() > MAX_SEARCH_QUERY_LENGTH) {
            throw new IllegalArgumentException("Search query must not exceed " + MAX_SEARCH_QUERY_LENGTH + " characters.");
        }

        Page<Invoice> result;
        if (trimmedQuery != null) {
            result = invoiceRepository.searchActiveInvoices(verificationStatus, reviewStatus, trimmedQuery, pageable);
        } else if (verificationStatus != null && reviewStatus != null) {
            result = invoiceRepository.findByArchivedFalseAndVerificationStatusAndReviewStatus(
                    verificationStatus, reviewStatus, pageable);
        } else if (verificationStatus != null) {
            result = invoiceRepository.findByArchivedFalseAndVerificationStatus(verificationStatus, pageable);
        } else if (reviewStatus != null) {
            result = invoiceRepository.findByArchivedFalseAndReviewStatus(reviewStatus, pageable);
        } else {
            result = invoiceRepository.findByArchivedFalse(pageable);
        }

        return PagedResponse.from(result.map(InvoiceSummaryResponse::from));
    }

    @Transactional(readOnly = true)
    public InvoiceDashboardStatsResponse getDashboardStats() {
        long total = invoiceRepository.countByArchivedFalse();
        long pendingReview = invoiceRepository.countByArchivedFalseAndReviewStatus(ReviewStatus.PENDING_REVIEW);
        long approved = invoiceRepository.countByArchivedFalseAndReviewStatus(ReviewStatus.APPROVED);
        long rejected = invoiceRepository.countByArchivedFalseAndReviewStatus(ReviewStatus.REJECTED);
        long requiresAttention = invoiceRepository.countByArchivedFalseAndReviewStatus(ReviewStatus.REQUIRES_ATTENTION);
        return new InvoiceDashboardStatsResponse(total, pendingReview, approved, rejected, requiresAttention);
    }

    @Transactional(readOnly = true)
    public List<AuditLogResponse> getAuditLogs(Long id) {
        findInvoiceOrThrow(id);
        return auditLogRepository.findByInvoiceIdOrderByOccurredAtAsc(id).stream()
                .map(AuditLogResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public InvoiceDetailResponse getInvoice(Long id) {
        Invoice invoice = findInvoiceOrThrow(id);
        int itemCount = Math.toIntExact(invoiceItemRepository.countByInvoiceId(id));
        List<VerificationIssue> issues = verificationIssueRepository.findByInvoiceIdOrderByCreatedAtAsc(id);
        int unresolvedCount = (int) issues.stream().filter(issue -> !issue.isResolved()).count();
        int unresolvedBlockingCount = (int) issues.stream()
                .filter(issue -> !issue.isResolved() && issue.isBlocksApproval())
                .count();
        return InvoiceDetailResponse.from(invoice, itemCount, unresolvedCount, unresolvedBlockingCount);
    }

    @Transactional(readOnly = true)
    public List<InvoiceItemResponse> getInvoiceItems(Long id) {
        findInvoiceOrThrow(id);
        return invoiceItemRepository.findByInvoiceIdOrderByLineNumberAsc(id).stream()
                .map(InvoiceItemResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<VerificationIssueResponse> getInvoiceIssues(Long id) {
        findInvoiceOrThrow(id);
        return verificationIssueRepository.findByInvoiceIdOrderByCreatedAtAsc(id).stream()
                .map(VerificationIssueResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public DocumentDownload loadDocument(Long id) {
        Invoice invoice = findInvoiceOrThrow(id);
        Resource resource = documentStorageService.loadAsResource(invoice.getStoredFilePath());
        return new DocumentDownload(
                resource,
                invoice.getOriginalFileName(),
                invoice.getContentType(),
                invoice.getFileSizeBytes()
        );
    }

    @Transactional
    public InvoiceArchiveResponse archiveInvoice(Long id) {
        Invoice invoice = findInvoiceOrThrow(id);
        if (invoice.isArchived()) {
            throw new InvoiceStateException("INVOICE_ALREADY_ARCHIVED", "Invoice " + id + " is already archived.");
        }

        String previousState = "archived=false, verificationStatus=" + invoice.getVerificationStatus()
                + ", reviewStatus=" + invoice.getReviewStatus()
                + ", activeFileSha256=" + invoice.getActiveFileSha256();
        Instant archivedAt = Instant.now();
        invoice.archive(archivedAt);
        Invoice saved = invoiceRepository.saveAndFlush(invoice);

        auditLogRepository.save(AuditLog.record(
                saved,
                AuditAction.ARCHIVED,
                previousState,
                "archived=true, verificationStatus=" + saved.getVerificationStatus()
                        + ", reviewStatus=" + saved.getReviewStatus()
                        + ", archivedAt=" + archivedAt,
                "SYSTEM"
        ));
        log.info("Archived invoice id={} at {}", id, archivedAt);
        return InvoiceArchiveResponse.from(saved);
    }

    private Invoice findInvoiceOrThrow(Long id) {
        if (id == null || id <= 0) {
            throw new IllegalArgumentException("Invoice ID must be a positive number.");
        }
        return invoiceRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Invoice " + id + " was not found."));
    }

    public record DocumentDownload(
            Resource resource,
            String originalFileName,
            String contentType,
            long fileSizeBytes
    ) {
    }
}
