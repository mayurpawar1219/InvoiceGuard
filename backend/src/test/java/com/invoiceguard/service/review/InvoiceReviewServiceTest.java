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
import com.invoiceguard.entity.VerificationIssue;
import com.invoiceguard.enums.AuditAction;
import com.invoiceguard.enums.IssueSeverity;
import com.invoiceguard.enums.IssueType;
import com.invoiceguard.enums.ReviewStatus;
import com.invoiceguard.enums.VerificationStatus;
import com.invoiceguard.exception.InvoiceStateException;
import com.invoiceguard.exception.UnauthorizedOverrideException;
import com.invoiceguard.repository.AuditLogRepository;
import com.invoiceguard.repository.InvoiceItemRepository;
import com.invoiceguard.repository.InvoiceRepository;
import com.invoiceguard.repository.VerificationIssueRepository;
import com.invoiceguard.service.duplicate.InvoiceNormalizationService;
import com.invoiceguard.service.invoice.InvoiceService;
import com.invoiceguard.service.verification.InvoiceVerificationService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class InvoiceReviewServiceTest {

    @Mock
    private InvoiceRepository invoiceRepository;
    @Mock
    private InvoiceItemRepository invoiceItemRepository;
    @Mock
    private VerificationIssueRepository verificationIssueRepository;
    @Mock
    private AuditLogRepository auditLogRepository;
    @Mock
    private InvoiceVerificationService verificationService;
    @Mock
    private InvoiceService invoiceService;
    @Mock
    private EntityManager entityManager;

    private InvoiceReviewService reviewService;

    @BeforeEach
    void setUp() {
        reviewService = new InvoiceReviewService(
                invoiceRepository,
                invoiceItemRepository,
                verificationIssueRepository,
                auditLogRepository,
                new InvoiceNormalizationService(),
                verificationService,
                invoiceService
        );
        ReflectionTestUtils.setField(reviewService, "entityManager", entityManager);
    }

    @Test
    void approvesValidInvoiceInsideTransactionAndWritesAuditLog() {
        Invoice invoice = createInvoice(10L, VerificationStatus.VALID, ReviewStatus.PENDING_REVIEW, 1L);
        when(invoiceRepository.findByIdWithWriteLock(10L)).thenReturn(Optional.of(invoice));
        lenient().when(invoiceRepository.findById(10L)).thenReturn(Optional.of(invoice));
        when(verificationService.verifyInsideApprovalTransaction(invoice))
                .thenReturn(validVerificationResponse(10L));
        when(invoiceRepository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));

        InvoiceReviewDecisionResponse decision = reviewService.approveInvoice(
                10L,
                new ApproveInvoiceRequest(1L, false, null, null, "Jane\r\n Clerk")
        );

        assertThat(decision.reviewStatus()).isEqualTo(ReviewStatus.APPROVED);
        assertThat(decision.overridden()).isFalse();
        assertThat(decision.performedBy()).isEqualTo("UNAUTHENTICATED_CLIENT:Jane Clerk");

        ArgumentCaptor<AuditLog> auditCaptor = ArgumentCaptor.forClass(AuditLog.class);
        verify(auditLogRepository).save(auditCaptor.capture());
        assertThat(auditCaptor.getValue().getAction()).isEqualTo(AuditAction.APPROVED);
        assertThat(auditCaptor.getValue().getPerformedBy()).isEqualTo("UNAUTHENTICATED_CLIENT:Jane Clerk");
        assertThat(auditCaptor.getValue().getPreviousValue()).contains("reviewStatus=PENDING_REVIEW");
        assertThat(auditCaptor.getValue().getNewValue()).contains("reviewStatus=APPROVED");
    }

    @Test
    void blocksApprovalWhenRevalidationFindsUnresolvedBlockingIssuesOrDuplicates() {
        Invoice invoice = createInvoice(10L, VerificationStatus.VALID, ReviewStatus.PENDING_REVIEW, 1L);
        VerificationIssueResponse blockingIssue = new VerificationIssueResponse(
                55L, "grandTotal", IssueType.ARITHMETIC_MISMATCH, IssueSeverity.ERROR,
                "Grand total mismatch", true, false, Instant.now(), null
        );
        InvoiceVerificationResponse blocked = new InvoiceVerificationResponse(
                10L, VerificationStatus.VALIDATION_FAILED, ReviewStatus.REQUIRES_ATTENTION, false,
                List.of(), List.of(), List.of(), List.of(), List.of(blockingIssue), List.of(), Instant.now()
        );
        when(invoiceRepository.findByIdWithWriteLock(10L)).thenReturn(Optional.of(invoice));
        lenient().when(invoiceRepository.findById(10L)).thenReturn(Optional.of(invoice));
        when(verificationService.verifyInsideApprovalTransaction(invoice)).thenReturn(blocked);

        assertThatThrownBy(() -> reviewService.approveInvoice(
                10L,
                new ApproveInvoiceRequest(1L, false, null, null, "Jane Clerk")
        ))
                .isInstanceOf(InvoiceStateException.class)
                .extracting(ex -> ((InvoiceStateException) ex).getErrorCode())
                .isEqualTo("APPROVAL_BLOCKED");
    }

    @Test
    void overrideFailsClosedWhenClientSuppliesSupervisorRoleUntilServerAuthExists() {
        Invoice invoice = createInvoice(10L, VerificationStatus.POTENTIAL_DUPLICATE, ReviewStatus.REQUIRES_ATTENTION, 1L);
        when(invoiceRepository.findByIdWithWriteLock(10L)).thenReturn(Optional.of(invoice));

        assertThatThrownBy(() -> reviewService.approveInvoice(
                10L,
                new ApproveInvoiceRequest(1L, true, "Emergency override", "ACCOUNTS_CLERK", "Jane Clerk")
        )).isInstanceOf(UnauthorizedOverrideException.class);

        assertThatThrownBy(() -> reviewService.approveInvoice(
                10L,
                new ApproveInvoiceRequest(1L, true, "Confirmed milestone billing", "FINANCE_SUPERVISOR", "Sarah Director")
        )).isInstanceOf(UnauthorizedOverrideException.class)
                .hasMessageContaining("server-side authentication");

        assertThat(invoice.getReviewStatus()).isEqualTo(ReviewStatus.REQUIRES_ATTENTION);
    }

    @Test
    void rejectsInvoiceWithReasonAndBlocksRepeatedStateTransitions() {
        Invoice invoice = createInvoice(10L, VerificationStatus.VALIDATION_FAILED, ReviewStatus.REQUIRES_ATTENTION, 2L);
        when(invoiceRepository.findByIdWithWriteLock(10L)).thenReturn(Optional.of(invoice));
        lenient().when(invoiceRepository.findById(10L)).thenReturn(Optional.of(invoice));
        when(invoiceRepository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));

        InvoiceReviewDecisionResponse rejected = reviewService.rejectInvoice(
                10L,
                new RejectInvoiceRequest(2L, "Incorrect supplier VAT number", "Clerk 1")
        );

        assertThat(rejected.reviewStatus()).isEqualTo(ReviewStatus.REJECTED);
        assertThatThrownBy(() -> reviewService.rejectInvoice(
                10L,
                new RejectInvoiceRequest(null, "Again", "Clerk 1")
        ))
                .isInstanceOf(InvoiceStateException.class)
                .extracting(ex -> ((InvoiceStateException) ex).getErrorCode())
                .isEqualTo("INVOICE_ALREADY_REJECTED");
    }

    @Test
    void resolvesIssuePreservingReasonAndAuditEntry() {
        Invoice invoice = createInvoice(10L, VerificationStatus.POTENTIAL_DUPLICATE, ReviewStatus.REQUIRES_ATTENTION, 1L);
        VerificationIssue issue = VerificationIssue.create(
                invoice, "invoiceNumber", IssueType.POTENTIAL_DUPLICATE, IssueSeverity.CRITICAL,
                "Potential duplicate #4", true
        );
        ReflectionTestUtils.setField(issue, "id", 88L);

        when(invoiceRepository.findByIdWithWriteLock(10L)).thenReturn(Optional.of(invoice));
        lenient().when(invoiceRepository.findById(10L)).thenReturn(Optional.of(invoice));
        when(verificationIssueRepository.findById(88L)).thenReturn(Optional.of(issue));
        when(verificationIssueRepository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        when(verificationService.recalculateStatusesAfterIssueResolution(invoice)).thenReturn(invoice);

        VerificationIssueResponse response = reviewService.resolveIssue(
                10L, 88L, new ResolveIssueRequest(1L, "Confirmed distinct invoice phase", "Clerk 1")
        );

        assertThat(response.resolved()).isTrue();
        assertThat(response.message()).contains("[Resolved: Confirmed distinct invoice phase]");
        verify(auditLogRepository).save(any(AuditLog.class));
    }

    @Test
    void correctsInvoiceFieldsReNormalizesAndRecalculatesVerification() {
        Invoice invoice = createInvoice(10L, VerificationStatus.VALIDATION_FAILED, ReviewStatus.REQUIRES_ATTENTION, 3L);
        when(invoiceRepository.findByIdWithWriteLock(10L)).thenReturn(Optional.of(invoice));
        lenient().when(invoiceRepository.findById(10L)).thenReturn(Optional.of(invoice));
        when(invoiceItemRepository.findByInvoiceIdOrderByLineNumberAsc(10L)).thenReturn(List.of());
        when(verificationIssueRepository.findByInvoiceIdOrderByCreatedAtAsc(10L)).thenReturn(List.of());
        when(invoiceRepository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        when(verificationService.verifyInsideApprovalTransaction(any())).thenReturn(validVerificationResponse(10L));
        when(invoiceService.getInvoice(10L)).thenReturn(new InvoiceDetailResponse(
                10L, "Corrected Vendor", "CORRECTED VENDOR", "INV-200", "INV-200",
                LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 30), "GBP",
                new BigDecimal("100.00"), new BigDecimal("20.00"), new BigDecimal("120.00"),
                VerificationStatus.VALID, ReviewStatus.PENDING_REVIEW, "bill.pdf", "application/pdf",
                1000L, "a".repeat(64), false, null, 4L, Instant.now(), Instant.now(), 1, 0, 0
        ));
        when(invoiceService.getInvoiceItems(10L)).thenReturn(List.of(
                new InvoiceItemResponse(1L, 1, "Road repair", new BigDecimal("2.0000"), new BigDecimal("50.0000"), new BigDecimal("100.00"))
        ));

        InvoiceCorrectionResponse result = reviewService.correctInvoice(
                10L,
                new InvoiceCorrectionRequest(
                        3L, "Corrected Vendor", "INV-200", LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 30),
                        "GBP", new BigDecimal("100.00"), new BigDecimal("20.00"), new BigDecimal("120.00"),
                        List.of(new LineItemCorrectionRequest(1, "Road repair", new BigDecimal("2"), new BigDecimal("50"), new BigDecimal("100"))),
                        "Fixed unit price typo", "Clerk 1"
                )
        );

        assertThat(result.invoice().vendorName()).isEqualTo("Corrected Vendor");
        assertThat(result.verification().verificationStatus()).isEqualTo(VerificationStatus.VALID);
        verify(auditLogRepository).save(any(AuditLog.class));
        verify(verificationService).verifyInsideApprovalTransaction(any());
    }

    private Invoice createInvoice(Long id, VerificationStatus verificationStatus, ReviewStatus reviewStatus, Long version) {
        Invoice invoice = Invoice.createUploaded("bill.pdf", "storage/bill.pdf", "application/pdf", 1024L, "a".repeat(64));
        invoice.applyExtraction("Acme Ltd", "ACME LTD", "INV-100", "INV-100",
                LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 30), "GBP",
                new BigDecimal("100.00"), new BigDecimal("20.00"), new BigDecimal("120.00"));
        invoice.updateStatuses(verificationStatus, reviewStatus);
        ReflectionTestUtils.setField(invoice, "id", id);
        ReflectionTestUtils.setField(invoice, "version", version);
        return invoice;
    }

    private InvoiceVerificationResponse validVerificationResponse(Long id) {
        return new InvoiceVerificationResponse(
                id, VerificationStatus.VALID, ReviewStatus.PENDING_REVIEW, true,
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), Instant.now()
        );
    }
}