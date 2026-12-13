package com.invoiceguard.service.verification;

import com.invoiceguard.config.ValidationProperties;
import com.invoiceguard.dto.response.VerificationCheckResult;
import com.invoiceguard.entity.Invoice;
import com.invoiceguard.entity.InvoiceItem;
import com.invoiceguard.enums.IssueSeverity;
import com.invoiceguard.enums.IssueType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class FinancialVerificationServiceTest {

    private FinancialVerificationService verificationService;

    @BeforeEach
    void setUp() {
        verificationService = new FinancialVerificationService(
                new ValidationProperties(new BigDecimal("0.01"), RoundingMode.HALF_UP, false, null)
        );
    }

    @Test
    void passesValidInvoiceWithExactBigDecimalCalculations() {
        Invoice invoice = createBaseInvoice("GBP", new BigDecimal("100.00"), new BigDecimal("20.00"), new BigDecimal("120.00"));
        List<InvoiceItem> items = List.of(
                new InvoiceItem(invoice, 1, "Service A", new BigDecimal("2.5000"), new BigDecimal("20.0000"), new BigDecimal("50.00")),
                new InvoiceItem(invoice, 2, "Service B", new BigDecimal("1.0000"), new BigDecimal("50.0000"), new BigDecimal("50.00"))
        );

        FinancialVerificationService.FinancialVerificationOutcome outcome = verificationService.verify(invoice, items);

        assertThat(outcome.failedChecks()).isEmpty();
        assertThat(outcome.notVerifiableChecks()).isEmpty();
        assertThat(outcome.issues()).isEmpty();
        assertThat(outcome.passedChecks()).extracting(VerificationCheckResult::checkName)
                .contains("LINE_ITEM_ARITHMETIC", "SUBTOTAL_RECONCILIATION", "GRAND_TOTAL_RECONCILIATION");
    }

    @Test
    void passesExplicitZeroTaxInvoice() {
        Invoice invoice = createBaseInvoice("GBP", new BigDecimal("100.00"), new BigDecimal("0.00"), new BigDecimal("100.00"));
        List<InvoiceItem> items = List.of(
                new InvoiceItem(invoice, 1, "Exempt Grant", new BigDecimal("1.0000"), new BigDecimal("100.0000"), new BigDecimal("100.00"))
        );

        FinancialVerificationService.FinancialVerificationOutcome outcome = verificationService.verify(invoice, items);

        assertThat(outcome.failedChecks()).isEmpty();
        assertThat(outcome.issues()).isEmpty();
    }

    @Test
    void rejectsMissingTaxEvenWhenSubtotalEqualsGrandTotal() {
        Invoice invoice = createBaseInvoice("GBP", new BigDecimal("100.00"), null, new BigDecimal("100.00"));
        List<InvoiceItem> items = List.of(
                new InvoiceItem(invoice, 1, "Service", new BigDecimal("1.0000"), new BigDecimal("100.0000"), new BigDecimal("100.00"))
        );

        FinancialVerificationService.FinancialVerificationOutcome outcome = verificationService.verify(invoice, items);

        assertThat(outcome.issues()).anySatisfy(issue -> {
            assertThat(issue.fieldName()).isEqualTo("taxAmount");
            assertThat(issue.issueType()).isEqualTo(IssueType.MISSING_REQUIRED_FIELD);
            assertThat(issue.blocksApproval()).isTrue();
        });
    }

    @Test
    void flagsIncorrectLineItemTotalAndGrandTotalAsBlockingFailures() {
        Invoice invoice = createBaseInvoice("GBP", new BigDecimal("100.00"), new BigDecimal("20.00"), new BigDecimal("135.00"));
        List<InvoiceItem> items = List.of(
                new InvoiceItem(invoice, 1, "Service A", new BigDecimal("2.0000"), new BigDecimal("40.0000"), new BigDecimal("100.00"))
        );

        FinancialVerificationService.FinancialVerificationOutcome outcome = verificationService.verify(invoice, items);

        assertThat(outcome.issues())
                .filteredOn(FinancialVerificationService.IssueDraft::blocksApproval)
                .extracting(FinancialVerificationService.IssueDraft::issueType)
                .contains(IssueType.ARITHMETIC_MISMATCH, IssueType.TAX_MISMATCH);
    }

    @Test
    void flagsMissingQuantityOrUnitPriceAsBlockingAndNeverReportsLineArithmeticPassed() {
        Invoice invoice = createBaseInvoice("GBP", new BigDecimal("100.00"), new BigDecimal("20.00"), new BigDecimal("120.00"));
        List<InvoiceItem> missingQty = List.of(
                new InvoiceItem(invoice, 1, "Bricks", null, new BigDecimal("10.0000"), new BigDecimal("100.00"))
        );
        List<InvoiceItem> missingUnitPrice = List.of(
                new InvoiceItem(invoice, 1, "Bricks", new BigDecimal("10.0000"), null, new BigDecimal("100.00"))
        );
        List<InvoiceItem> missingLineTotal = List.of(
                new InvoiceItem(invoice, 1, "Bricks", new BigDecimal("10.0000"), new BigDecimal("10.0000"), null)
        );

        for (List<InvoiceItem> caseItems : List.of(missingQty, missingUnitPrice, missingLineTotal)) {
            FinancialVerificationService.FinancialVerificationOutcome outcome = verificationService.verify(invoice, caseItems);
            assertThat(outcome.passedChecks()).extracting(VerificationCheckResult::checkName)
                    .doesNotContain("LINE_ITEM_ARITHMETIC");
            assertThat(outcome.notVerifiableChecks()).extracting(VerificationCheckResult::checkName)
                    .contains("LINE_ITEM_ARITHMETIC");
            assertThat(outcome.issues()).anyMatch(i -> i.issueType() == IssueType.MISSING_REQUIRED_FIELD && i.blocksApproval());
        }
    }

    @Test
    void treatsLumpSumLineItemAsNotVerifiableWithExplicitNonBlockingWarningAndNoDuplicateEntries() {
        Invoice invoice = createBaseInvoice("GBP", new BigDecimal("500.00"), new BigDecimal("100.00"), new BigDecimal("600.00"));
        List<InvoiceItem> items = List.of(
                new InvoiceItem(invoice, 1, "Annual Software Support Retainer", null, null, new BigDecimal("500.00"))
        );

        FinancialVerificationService.FinancialVerificationOutcome outcome = verificationService.verify(invoice, items);

        assertThat(outcome.failedChecks()).isEmpty();
        assertThat(outcome.passedChecks()).extracting(VerificationCheckResult::checkName)
                .doesNotContain("LINE_ITEM_ARITHMETIC");
        assertThat(outcome.notVerifiableChecks()).extracting(VerificationCheckResult::checkName)
                .containsExactly("LINE_ITEM_ARITHMETIC");
        assertThat(outcome.warnings()).extracting(VerificationCheckResult::checkName)
                .contains("LUMP_SUM_LINE_ITEM");
        assertThat(outcome.issues()).singleElement().satisfies(issue -> {
            assertThat(issue.fieldName()).isEqualTo("lineItems[1]");
            assertThat(issue.severity()).isEqualTo(IssueSeverity.WARNING);
            assertThat(issue.blocksApproval()).isFalse();
            assertThat(issue.message()).contains("lump-sum");
        });
    }

    @Test
    void doesNotConfuseUncertainLineItemExtractionWithConfirmedLumpSum() {
        Invoice invoice = createBaseInvoice("GBP", new BigDecimal("500.00"), new BigDecimal("100.00"), new BigDecimal("600.00"));
        List<InvoiceItem> items = List.of(
                new InvoiceItem(invoice, 1, "Office Furniture", null, null, new BigDecimal("500.00"))
        );

        FinancialVerificationService.FinancialVerificationOutcome outcome =
                verificationService.verify(invoice, items, Set.of(1));

        assertThat(outcome.warnings()).isEmpty();
        assertThat(outcome.failedChecks()).extracting(VerificationCheckResult::checkName)
                .contains("LINE_ITEM_ARITHMETIC");
        assertThat(outcome.notVerifiableChecks()).extracting(VerificationCheckResult::checkName)
                .containsExactly("LINE_ITEM_ARITHMETIC");
        assertThat(outcome.notVerifiableChecks().get(0).detail()).contains("uncertain/missing unit data: 1");
    }

    @Test
    void failsAndMarksNotVerifiableWhenInvoiceHasZeroLineItems() {
        Invoice invoice = createBaseInvoice("GBP", new BigDecimal("100.00"), new BigDecimal("20.00"), new BigDecimal("120.00"));

        FinancialVerificationService.FinancialVerificationOutcome outcome = verificationService.verify(invoice, List.of());

        assertThat(outcome.passedChecks()).extracting(VerificationCheckResult::checkName)
                .doesNotContain("LINE_ITEM_ARITHMETIC");
        assertThat(outcome.notVerifiableChecks()).extracting(VerificationCheckResult::checkName)
                .contains("LINE_ITEM_ARITHMETIC", "SUBTOTAL_RECONCILIATION");
        assertThat(outcome.issues()).anyMatch(i ->
                "lineItems".equals(i.fieldName())
                        && i.issueType() == IssueType.MISSING_REQUIRED_FIELD
                        && i.blocksApproval());
    }

    @Test
    void flagsCumulativeRoundingDriftAcrossMultipleLinesEvenWhenEachLineIsWithinTolerance() {
        // 3 lines each off by +0.01 (individually within 0.01 tolerance), total drift = 0.03 > 0.01
        Invoice invoice = createBaseInvoice("GBP", new BigDecimal("30.03"), new BigDecimal("0.00"), new BigDecimal("30.03"));
        List<InvoiceItem> items = List.of(
                new InvoiceItem(invoice, 1, "Item 1", new BigDecimal("1.0000"), new BigDecimal("10.0000"), new BigDecimal("10.01")),
                new InvoiceItem(invoice, 2, "Item 2", new BigDecimal("1.0000"), new BigDecimal("10.0000"), new BigDecimal("10.01")),
                new InvoiceItem(invoice, 3, "Item 3", new BigDecimal("1.0000"), new BigDecimal("10.0000"), new BigDecimal("10.01"))
        );

        FinancialVerificationService.FinancialVerificationOutcome outcome = verificationService.verify(invoice, items);

        assertThat(outcome.failedChecks()).extracting(VerificationCheckResult::checkName)
                .contains("CUMULATIVE_ROUNDING_DRIFT");
        assertThat(outcome.issues()).anyMatch(i ->
                i.issueType() == IssueType.ARITHMETIC_MISMATCH
                        && i.blocksApproval()
                        && i.message().contains("Cumulative line-item rounding drift"));
    }

    @Test
    void flagsThreeDecimalCurrencyAsBlockingWithoutSilentlyRounding() {
        Invoice invoice = createBaseInvoice("KWD", new BigDecimal("100.00"), new BigDecimal("0.00"), new BigDecimal("100.00"));
        List<InvoiceItem> items = List.of(
                new InvoiceItem(invoice, 1, "Item", new BigDecimal("1.0000"), new BigDecimal("100.0000"), new BigDecimal("100.00"))
        );

        FinancialVerificationService.FinancialVerificationOutcome outcome = verificationService.verify(invoice, items);

        assertThat(outcome.issues())
                .anySatisfy(issue -> {
                    assertThat(issue.issueType()).isEqualTo(IssueType.UNKNOWN_CURRENCY);
                    assertThat(issue.blocksApproval()).isTrue();
                    assertThat(issue.message()).contains("3 decimal minor units");
                });
    }

    @Test
    void treatsMissingDueDateAsNonBlockingWarning() {
        Invoice invoice = Invoice.createUploaded("bill.pdf", "storage/bill.pdf", "application/pdf", 1000L, "a".repeat(64));
        invoice.applyExtraction("Acme Ltd", "ACME LTD", "INV-1", "INV-1",
                LocalDate.of(2026, 12, 1), null, "GBP",
                new BigDecimal("50.00"), new BigDecimal("10.00"), new BigDecimal("60.00"));
        List<InvoiceItem> items = List.of(
                new InvoiceItem(invoice, 1, "Item", new BigDecimal("1.0000"), new BigDecimal("50.0000"), new BigDecimal("50.00"))
        );

        FinancialVerificationService.FinancialVerificationOutcome outcome = verificationService.verify(invoice, items);

        assertThat(outcome.failedChecks()).isEmpty();
        assertThat(outcome.warnings()).isNotEmpty();
        assertThat(outcome.issues()).allMatch(issue -> !issue.blocksApproval());
    }

    @Test
    void detectsIncorrectSubtotalNegativeValuesZeroQuantityMissingCurrencyAndHalfUpRounding() {
        Invoice invoice = createBaseInvoice(null, new BigDecimal("200.00"), new BigDecimal("-5.00"), new BigDecimal("-10.00"));
        List<InvoiceItem> items = List.of(
                new InvoiceItem(invoice, 1, "Zero Qty Line", BigDecimal.ZERO, new BigDecimal("10.0000"), BigDecimal.ZERO),
                new InvoiceItem(invoice, 2, "Half-Up Rounded Line", new BigDecimal("2.5000"), new BigDecimal("3.3350"), new BigDecimal("8.34")),
                new InvoiceItem(invoice, 3, "Negative Price", new BigDecimal("1.0000"), new BigDecimal("-1.0000"), new BigDecimal("-1.00"))
        );

        FinancialVerificationService.FinancialVerificationOutcome outcome = verificationService.verify(invoice, items);

        assertThat(outcome.issues()).anyMatch(i -> i.issueType() == IssueType.UNKNOWN_CURRENCY && i.blocksApproval());
        assertThat(outcome.issues()).anyMatch(i -> i.issueType() == IssueType.NEGATIVE_OR_ZERO_AMOUNT && "taxAmount".equals(i.fieldName()));
        assertThat(outcome.issues()).anyMatch(i -> i.issueType() == IssueType.NEGATIVE_OR_ZERO_AMOUNT && "lineItems[1].quantity".equals(i.fieldName()));
        assertThat(outcome.issues()).anyMatch(i -> i.issueType() == IssueType.ARITHMETIC_MISMATCH && "subtotal".equals(i.fieldName()));
        // Line 2 (2.5 * 3.335 = 8.3375 -> 8.34 HALF_UP) should NOT trigger arithmetic mismatch
        assertThat(outcome.issues()).noneMatch(i -> "lineItems[2].lineTotal".equals(i.fieldName()));
    }

    private Invoice createBaseInvoice(String currency, BigDecimal subtotal, BigDecimal tax, BigDecimal grandTotal) {
        Invoice invoice = Invoice.createUploaded("bill.pdf", "storage/bill.pdf", "application/pdf", 1000L, "f".repeat(64));
        invoice.applyExtraction("Acme Ltd", "ACME LTD", "INV-100", "INV-100",
                LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 30), currency,
                subtotal, tax, grandTotal);
        return invoice;
    }
}
