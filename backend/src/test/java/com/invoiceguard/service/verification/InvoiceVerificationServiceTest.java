package com.invoiceguard.service.verification;

import com.invoiceguard.config.ValidationProperties;
import com.invoiceguard.dto.response.ApprovalReadinessResponse;
import com.invoiceguard.dto.response.InvoiceVerificationResponse;
import com.invoiceguard.dto.response.PotentialDuplicateReference;
import com.invoiceguard.entity.AuditLog;
import com.invoiceguard.entity.Invoice;
import com.invoiceguard.entity.InvoiceItem;
import com.invoiceguard.entity.VerificationIssue;
import com.invoiceguard.enums.IssueSeverity;
import com.invoiceguard.enums.IssueType;
import com.invoiceguard.enums.ReviewStatus;
import com.invoiceguard.enums.VerificationStatus;
import com.invoiceguard.exception.InvoiceStateException;
import com.invoiceguard.repository.AuditLogRepository;
import com.invoiceguard.repository.InvoiceItemRepository;
import com.invoiceguard.repository.InvoiceRepository;
import com.invoiceguard.repository.VerificationIssueRepository;
import com.invoiceguard.service.duplicate.PotentialDuplicateDetectionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class InvoiceVerificationServiceTest {

    @Mock
    private InvoiceRepository invoiceRepository;
    @Mock
    private InvoiceItemRepository invoiceItemRepository;
    @Mock
    private VerificationIssueRepository verificationIssueRepository;
    @Mock
    private AuditLogRepository auditLogRepository;
    @Mock
    private PotentialDuplicateDetectionService duplicateDetectionService;

    private InvoiceVerificationService verificationService;

    @BeforeEach
    void setUp() {
        FinancialVerificationService financialService = new FinancialVerificationService(
                new ValidationProperties(new BigDecimal("0.01"), RoundingMode.HALF_UP, false, null)
        );
        verificationService = new InvoiceVerificationService(
                invoiceRepository,
                invoiceItemRepository,
                verificationIssueRepository,
                auditLogRepository,
                financialService,
                duplicateDetectionService
        );
    }

    @Test
    void rejectsReVerificationOfApprovedInvoiceWithConflict() {
        Invoice approved = createExtractedInvoice(ReviewStatus.APPROVED, VerificationStatus.VALID);
        when(invoiceRepository.findById(10L)).thenReturn(Optional.of(approved));

        assertThatThrownBy(() -> verificationService.verify(10L))
                .isInstanceOf(InvoiceStateException.class)
                .extracting(ex -> ((InvoiceStateException) ex).getErrorCode())
                .isEqualTo("INVOICE_ALREADY_APPROVED");

        verifyNoInteractions(invoiceItemRepository, verificationIssueRepository, auditLogRepository);
    }

    @Test
    void approvalReadinessReturnsFalseForAlreadyApprovedInvoice() {
        Invoice approved = createExtractedInvoice(ReviewStatus.APPROVED, VerificationStatus.VALID);
        when(invoiceRepository.findById(10L)).thenReturn(Optional.of(approved));
        when(invoiceItemRepository.findByInvoiceIdOrderByLineNumberAsc(10L)).thenReturn(List.of(
                new InvoiceItem(approved, 1, "Services", new BigDecimal("1.0000"), new BigDecimal("100.0000"), new BigDecimal("100.00"))
        ));
        when(verificationIssueRepository.findByInvoiceIdOrderByCreatedAtAsc(10L)).thenReturn(List.of());
        when(duplicateDetectionService.findPotentialDuplicates(approved)).thenReturn(List.of());

        ApprovalReadinessResponse readiness = verificationService.getApprovalReadiness(10L);

        assertThat(readiness.readyForApproval()).isFalse();
        assertThat(readiness.reviewStatus()).isEqualTo(ReviewStatus.APPROVED);
        assertThat(readiness.summary()).contains("already been approved");
    }

    @Test
    void approvalReadinessDetectsLiveNewDuplicateCandidateAndFlagsStaleVerification() {
        Invoice validInvoice = createExtractedInvoice(ReviewStatus.PENDING_REVIEW, VerificationStatus.VALID);
        when(invoiceRepository.findById(10L)).thenReturn(Optional.of(validInvoice));
        when(invoiceItemRepository.findByInvoiceIdOrderByLineNumberAsc(10L)).thenReturn(List.of(
                new InvoiceItem(validInvoice, 1, "Services", new BigDecimal("1.0000"), new BigDecimal("100.0000"), new BigDecimal("100.00"))
        ));
        when(verificationIssueRepository.findByInvoiceIdOrderByCreatedAtAsc(10L)).thenReturn(List.of());
        when(duplicateDetectionService.findPotentialDuplicates(validInvoice)).thenReturn(List.of(
                new PotentialDuplicateReference(99L, "copy.pdf", "Acme Ltd", "INV-100", new BigDecimal("120.00"), Instant.now())
        ));

        ApprovalReadinessResponse readiness = verificationService.getApprovalReadiness(10L);

        assertThat(readiness.staleVerificationDetected()).isTrue();
        assertThat(readiness.readyForApproval()).isFalse();
        assertThat(readiness.summary()).contains("#99").contains("stale");
    }

    @Test
    void verifyLogsReviewStatusAndDoesNotTreatUncertainLineAsConfirmedLumpSum() {
        Invoice extracted = createExtractedInvoice(ReviewStatus.REQUIRES_ATTENTION, VerificationStatus.UNCERTAIN_EXTRACTION);
        VerificationIssue openUncertainty = VerificationIssue.create(
                extracted,
                "lineItems[1].quantity",
                IssueType.UNCERTAIN_EXTRACTION,
                IssueSeverity.WARNING,
                "Faded quantity column",
                true
        );

        when(invoiceRepository.findById(any())).thenReturn(Optional.of(extracted));
        when(invoiceItemRepository.findByInvoiceIdOrderByLineNumberAsc(any())).thenReturn(List.of(
                new InvoiceItem(extracted, 1, "Hardware Bundle", null, null, new BigDecimal("100.00"))
        ));
        when(verificationIssueRepository.findByInvoiceIdOrderByCreatedAtAsc(any())).thenReturn(List.of(openUncertainty));
        when(duplicateDetectionService.findPotentialDuplicates(extracted)).thenReturn(List.of());
        when(invoiceRepository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));

        InvoiceVerificationResponse response = verificationService.verifyInsideApprovalTransaction(extracted);

        assertThat(response.readyForApproval()).isFalse();
        assertThat(response.verificationStatus()).isEqualTo(VerificationStatus.UNCERTAIN_EXTRACTION);
        assertThat(response.warnings()).isEmpty();
        assertThat(response.failedChecks()).anyMatch(c -> "LINE_ITEM_ARITHMETIC".equals(c.checkName()));

        ArgumentCaptor<AuditLog> logCaptor = ArgumentCaptor.forClass(AuditLog.class);
        verify(auditLogRepository).save(logCaptor.capture());
        assertThat(logCaptor.getValue().getPreviousValue()).contains("reviewStatus=REQUIRES_ATTENTION");
        assertThat(logCaptor.getValue().getNewValue()).contains("reviewStatus=REQUIRES_ATTENTION");
    }

    private Invoice createExtractedInvoice(ReviewStatus reviewStatus, VerificationStatus verificationStatus) {
        Invoice invoice = Invoice.createUploaded("bill.pdf", "storage/bill.pdf", "application/pdf", 1024L, "a".repeat(64));
        invoice.applyExtraction("Acme Ltd", "ACME LTD", "INV-100", "INV-100",
                LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 30), "GBP",
                new BigDecimal("100.00"), new BigDecimal("20.00"), new BigDecimal("120.00"));
        invoice.updateStatuses(verificationStatus, reviewStatus);
        return invoice;
    }
}