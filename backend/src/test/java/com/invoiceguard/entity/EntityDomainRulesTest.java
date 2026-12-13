package com.invoiceguard.entity;

import com.invoiceguard.enums.AuditAction;
import com.invoiceguard.enums.IssueSeverity;
import com.invoiceguard.enums.IssueType;
import com.invoiceguard.enums.ReviewStatus;
import com.invoiceguard.enums.VerificationStatus;
import com.invoiceguard.repository.AuditLogRepository;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EntityDomainRulesTest {

    @Test
    void createdInvoiceStartsPendingExtractionWithNoFabricatedFields() {
        Invoice invoice = Invoice.createUploaded(
                "council-bill.pdf",
                "2026/12/uuid-bill.pdf",
                "application/pdf",
                2048L,
                "a".repeat(64)
        );

        assertThat(invoice.getVerificationStatus()).isEqualTo(VerificationStatus.PENDING_EXTRACTION);
        assertThat(invoice.getReviewStatus()).isEqualTo(ReviewStatus.PENDING_REVIEW);
        assertThat(invoice.isArchived()).isFalse();
        assertThat(invoice.getVendorName()).isNull();
        assertThat(invoice.getInvoiceNumber()).isNull();
        assertThat(invoice.getCurrency()).isNull();
        assertThat(invoice.getGrandTotal()).isNull();
    }

    @Test
    void archivingTwiceIsRejected() {
        Invoice invoice = Invoice.createUploaded(
                "bill.pdf",
                "uuid-bill.pdf",
                "application/pdf",
                1024L,
                "b".repeat(64)
        );
        Instant archivedAt = Instant.parse("2026-12-10T10:00:00Z");

        invoice.archive(archivedAt);

        assertThat(invoice.isArchived()).isTrue();
        assertThat(invoice.getArchivedAt()).isEqualTo(archivedAt);
        assertThatThrownBy(() -> invoice.archive(Instant.now()))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void verificationIssueRequiresExplicitBlockingFlagAndResolvesOnce() {
        Invoice invoice = Invoice.createUploaded("bill.pdf", "uuid.pdf", "application/pdf", 512L, "c".repeat(64));

        VerificationIssue blocking = VerificationIssue.create(
                invoice,
                "grandTotal",
                IssueType.ARITHMETIC_MISMATCH,
                IssueSeverity.ERROR,
                "Subtotal plus tax does not match grand total",
                true
        );
        VerificationIssue nonBlocking = VerificationIssue.create(
                invoice,
                "dueDate",
                IssueType.MISSING_REQUIRED_FIELD,
                IssueSeverity.WARNING,
                "Due date not stated on document",
                false
        );

        assertThat(blocking.isBlocksApproval()).isTrue();
        assertThat(blocking.isResolved()).isFalse();
        assertThat(nonBlocking.isBlocksApproval()).isFalse();

        Instant resolvedAt = Instant.parse("2026-12-10T10:15:00Z");
        blocking.resolve(resolvedAt);

        assertThat(blocking.isResolved()).isTrue();
        assertThat(blocking.getResolvedAt()).isEqualTo(resolvedAt);
        assertThatThrownBy(() -> blocking.resolve(Instant.now()))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void invoiceItemPreservesLineOrderAndNullableDescription() {
        Invoice invoice = Invoice.createUploaded("bill.pdf", "uuid.pdf", "application/pdf", 512L, "d".repeat(64));

        InvoiceItem partialItem = new InvoiceItem(
                invoice,
                1,
                null,
                new BigDecimal("2.5000"),
                new BigDecimal("19.9900"),
                new BigDecimal("49.98")
        );

        assertThat(partialItem.getLineNumber()).isEqualTo(1);
        assertThat(partialItem.getDescription()).isNull();
        assertThat(partialItem.getQuantity()).isEqualByComparingTo("2.5000");
        assertThat(partialItem.getLineTotal()).isEqualByComparingTo("49.98");

        assertThatThrownBy(() -> new InvoiceItem(invoice, 0, "Invalid", BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void auditLogRepositoryExposesOnlyAppendAndReadOperations() {
        var methodNames = Arrays.stream(AuditLogRepository.class.getMethods())
                .map(Method::getName)
                .toList();

        assertThat(methodNames).containsExactlyInAnyOrder("save", "findByInvoiceIdOrderByOccurredAtAsc");
        assertThat(methodNames).noneMatch(name -> name.startsWith("delete") || name.startsWith("remove"));

        Invoice invoice = Invoice.createUploaded("bill.pdf", "uuid.pdf", "application/pdf", 512L, "e".repeat(64));
        AuditLog log = AuditLog.record(invoice, AuditAction.UPLOADED, null, "PENDING_EXTRACTION", "SYSTEM");
        assertThat(log.getAction()).isEqualTo(AuditAction.UPLOADED);
        assertThat(log.getPerformedBy()).isEqualTo("SYSTEM");
    }
}
