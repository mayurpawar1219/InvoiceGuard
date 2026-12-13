package com.invoiceguard.controller;

import com.invoiceguard.dto.request.ApproveInvoiceRequest;
import com.invoiceguard.dto.request.InvoiceCorrectionRequest;
import com.invoiceguard.dto.request.RejectInvoiceRequest;
import com.invoiceguard.dto.request.ResolveIssueRequest;
import com.invoiceguard.dto.response.ApprovalReadinessResponse;
import com.invoiceguard.dto.response.AuditLogResponse;
import com.invoiceguard.dto.response.InvoiceArchiveResponse;
import com.invoiceguard.dto.response.InvoiceCorrectionResponse;
import com.invoiceguard.dto.response.InvoiceDashboardStatsResponse;
import com.invoiceguard.dto.response.InvoiceDetailResponse;
import com.invoiceguard.dto.response.InvoiceExtractionResponse;
import com.invoiceguard.dto.response.InvoiceItemResponse;
import com.invoiceguard.dto.response.InvoiceReviewDecisionResponse;
import com.invoiceguard.dto.response.InvoiceSummaryResponse;
import com.invoiceguard.dto.response.InvoiceUploadResponse;
import com.invoiceguard.dto.response.InvoiceVerificationResponse;
import com.invoiceguard.dto.response.PagedResponse;
import com.invoiceguard.dto.response.VerificationIssueResponse;
import com.invoiceguard.enums.ReviewStatus;
import com.invoiceguard.enums.VerificationStatus;
import com.invoiceguard.service.extraction.InvoiceExtractionService;
import com.invoiceguard.service.invoice.InvoiceService;
import com.invoiceguard.service.invoice.InvoiceUploadService;
import com.invoiceguard.service.review.InvoiceReviewService;
import com.invoiceguard.service.verification.InvoiceVerificationService;
import jakarta.validation.Valid;
import org.springframework.core.io.Resource;
import org.springframework.data.domain.Sort;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;

@RestController
@RequestMapping("/api/invoices")
public class InvoiceController {

    private final InvoiceUploadService invoiceUploadService;
    private final InvoiceService invoiceService;
    private final InvoiceExtractionService invoiceExtractionService;
    private final InvoiceVerificationService invoiceVerificationService;
    private final InvoiceReviewService invoiceReviewService;

    public InvoiceController(
            InvoiceUploadService invoiceUploadService,
            InvoiceService invoiceService,
            InvoiceExtractionService invoiceExtractionService,
            InvoiceVerificationService invoiceVerificationService,
            InvoiceReviewService invoiceReviewService
    ) {
        this.invoiceUploadService = invoiceUploadService;
        this.invoiceService = invoiceService;
        this.invoiceExtractionService = invoiceExtractionService;
        this.invoiceVerificationService = invoiceVerificationService;
        this.invoiceReviewService = invoiceReviewService;
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<InvoiceUploadResponse> upload(@RequestPart("file") MultipartFile file) {
        InvoiceUploadResponse response = invoiceUploadService.upload(file);
        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}")
                .buildAndExpand(response.id())
                .toUri();
        return ResponseEntity.created(location).body(response);
    }

    @GetMapping
    public ResponseEntity<PagedResponse<InvoiceSummaryResponse>> listInvoices(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(defaultValue = "createdAt") String sortBy,
            @RequestParam(defaultValue = "DESC") Sort.Direction direction,
            @RequestParam(required = false) VerificationStatus verificationStatus,
            @RequestParam(required = false) ReviewStatus reviewStatus,
            @RequestParam(required = false) String query
    ) {
        return ResponseEntity.ok(invoiceService.listInvoices(
                page, size, sortBy, direction, verificationStatus, reviewStatus, query));
    }

    @GetMapping("/stats")
    public ResponseEntity<InvoiceDashboardStatsResponse> getDashboardStats() {
        return ResponseEntity.ok(invoiceService.getDashboardStats());
    }

    @GetMapping("/{id}")
    public ResponseEntity<InvoiceDetailResponse> getInvoice(@PathVariable Long id) {
        return ResponseEntity.ok(invoiceService.getInvoice(id));
    }

    @GetMapping("/{id}/items")
    public ResponseEntity<List<InvoiceItemResponse>> getInvoiceItems(@PathVariable Long id) {
        return ResponseEntity.ok(invoiceService.getInvoiceItems(id));
    }

    @GetMapping("/{id}/issues")
    public ResponseEntity<List<VerificationIssueResponse>> getInvoiceIssues(@PathVariable Long id) {
        return ResponseEntity.ok(invoiceService.getInvoiceIssues(id));
    }

    @GetMapping("/{id}/audit-logs")
    public ResponseEntity<List<AuditLogResponse>> getInvoiceAuditLogs(@PathVariable Long id) {
        return ResponseEntity.ok(invoiceService.getAuditLogs(id));
    }

    @GetMapping("/{id}/file")
    public ResponseEntity<Resource> downloadInvoiceFile(@PathVariable Long id) {
        InvoiceService.DocumentDownload download = invoiceService.loadDocument(id);
        ContentDisposition disposition = ContentDisposition.attachment()
                .filename(download.originalFileName(), StandardCharsets.UTF_8)
                .build();

        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(download.contentType()))
                .contentLength(download.fileSizeBytes())
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .header(HttpHeaders.CACHE_CONTROL, "no-store, no-cache, must-revalidate, private")
                .header(HttpHeaders.PRAGMA, "no-cache")
                .header("X-Content-Type-Options", "nosniff")
                .header("X-Frame-Options", "SAMEORIGIN")
                .header("Content-Security-Policy", "default-src 'none'; sandbox")
                .body(download.resource());
    }

    @PatchMapping("/{id}/archive")
    public ResponseEntity<InvoiceArchiveResponse> archiveInvoice(@PathVariable Long id) {
        return ResponseEntity.ok(invoiceService.archiveInvoice(id));
    }

    @PostMapping("/{id}/extract")
    public ResponseEntity<InvoiceExtractionResponse> extractInvoice(@PathVariable Long id) {
        return ResponseEntity.ok(invoiceExtractionService.extract(id));
    }

    @PostMapping("/{id}/verify")
    public ResponseEntity<InvoiceVerificationResponse> verifyInvoice(@PathVariable Long id) {
        return ResponseEntity.ok(invoiceVerificationService.verify(id));
    }

    @GetMapping("/{id}/approval-readiness")
    public ResponseEntity<ApprovalReadinessResponse> getApprovalReadiness(@PathVariable Long id) {
        return ResponseEntity.ok(invoiceVerificationService.getApprovalReadiness(id));
    }

    @PostMapping("/{id}/issues/{issueId}/resolve")
    public ResponseEntity<VerificationIssueResponse> resolveIssue(
            @PathVariable Long id,
            @PathVariable Long issueId,
            @Valid @RequestBody ResolveIssueRequest request
    ) {
        return ResponseEntity.ok(invoiceReviewService.resolveIssue(id, issueId, request));
    }

    @PutMapping("/{id}/corrections")
    public ResponseEntity<InvoiceCorrectionResponse> correctInvoice(
            @PathVariable Long id,
            @Valid @RequestBody InvoiceCorrectionRequest request
    ) {
        return ResponseEntity.ok(invoiceReviewService.correctInvoice(id, request));
    }

    @PostMapping("/{id}/approve")
    public ResponseEntity<InvoiceReviewDecisionResponse> approveInvoice(
            @PathVariable Long id,
            @Valid @RequestBody(required = false) ApproveInvoiceRequest request
    ) {
        ApproveInvoiceRequest payload = request != null
                ? request
                : new ApproveInvoiceRequest(null, false, null, null, null);
        return ResponseEntity.ok(invoiceReviewService.approveInvoice(id, payload));
    }

    @PostMapping("/{id}/reject")
    public ResponseEntity<InvoiceReviewDecisionResponse> rejectInvoice(
            @PathVariable Long id,
            @Valid @RequestBody RejectInvoiceRequest request
    ) {
        return ResponseEntity.ok(invoiceReviewService.rejectInvoice(id, request));
    }
}
