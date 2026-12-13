package com.invoiceguard.service.verification;

import com.invoiceguard.config.ValidationProperties;
import com.invoiceguard.dto.response.VerificationCheckResult;
import com.invoiceguard.entity.Invoice;
import com.invoiceguard.entity.InvoiceItem;
import com.invoiceguard.enums.IssueSeverity;
import com.invoiceguard.enums.IssueType;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Currency;
import java.util.List;
import java.util.Set;

@Service
public class FinancialVerificationService {

    private static final int SUPPORTED_MINOR_UNIT_SCALE = 2;

    private final ValidationProperties validationProperties;

    public FinancialVerificationService(ValidationProperties validationProperties) {
        this.validationProperties = validationProperties;
    }

    public FinancialVerificationOutcome verify(Invoice invoice, List<InvoiceItem> items) {
        return verify(invoice, items, Set.of());
    }

    public FinancialVerificationOutcome verify(
            Invoice invoice,
            List<InvoiceItem> items,
            Set<Integer> uncertainLineNumbers
    ) {
        Set<Integer> uncertainLines = uncertainLineNumbers == null ? Set.of() : uncertainLineNumbers;
        List<VerificationCheckResult> passedChecks = new ArrayList<>();
        List<VerificationCheckResult> failedChecks = new ArrayList<>();
        List<VerificationCheckResult> warnings = new ArrayList<>();
        List<VerificationCheckResult> notVerifiableChecks = new ArrayList<>();
        List<IssueDraft> issues = new ArrayList<>();

        verifyRequiredFieldsAndCurrency(invoice, passedChecks, failedChecks, warnings, issues);
        verifyDates(invoice, passedChecks, failedChecks, issues);
        verifyNonNegativeValues(invoice, items, passedChecks, failedChecks, issues);
        verifyLineItemArithmetic(items, uncertainLines, passedChecks, failedChecks, warnings, notVerifiableChecks, issues);
        verifySubtotal(invoice, items, passedChecks, failedChecks, warnings, notVerifiableChecks, issues);
        verifyGrandTotal(invoice, passedChecks, failedChecks, warnings, notVerifiableChecks, issues);

        return new FinancialVerificationOutcome(
                List.copyOf(passedChecks),
                List.copyOf(failedChecks),
                List.copyOf(warnings),
                List.copyOf(notVerifiableChecks),
                List.copyOf(issues)
        );
    }

    private void verifyRequiredFieldsAndCurrency(
            Invoice invoice,
            List<VerificationCheckResult> passed,
            List<VerificationCheckResult> failed,
            List<VerificationCheckResult> warnings,
            List<IssueDraft> issues
    ) {
        boolean metadataComplete = true;

        if (isBlank(invoice.getVendorName())) {
            metadataComplete = false;
            addFailure("REQUIRED_VENDOR", "vendorName", IssueType.MISSING_REQUIRED_FIELD, IssueSeverity.ERROR,
                    "Vendor name is missing.", true, failed, issues);
        }
        if (isBlank(invoice.getInvoiceNumber())) {
            metadataComplete = false;
            addFailure("REQUIRED_INVOICE_NUMBER", "invoiceNumber", IssueType.MISSING_REQUIRED_FIELD, IssueSeverity.ERROR,
                    "Invoice number is missing.", true, failed, issues);
        }
        if (invoice.getInvoiceDate() == null) {
            metadataComplete = false;
            addFailure("REQUIRED_INVOICE_DATE", "invoiceDate", IssueType.MISSING_REQUIRED_FIELD, IssueSeverity.ERROR,
                    "Invoice date is missing.", true, failed, issues);
        }
        if (invoice.getDueDate() == null) {
            addWarning("DUE_DATE_PRESENT", "dueDate", IssueType.MISSING_REQUIRED_FIELD,
                    "Due date is not specified on the invoice.", false, warnings, issues);
        }

        boolean currencyValid = false;
        if (isBlank(invoice.getCurrency())) {
            metadataComplete = false;
            addFailure("CURRENCY_VALID", "currency", IssueType.UNKNOWN_CURRENCY, IssueSeverity.ERROR,
                    "Invoice currency is missing or unknown; cannot verify monetary precision without human confirmation.",
                    true, failed, issues);
        } else {
            currencyValid = verifyCurrencyPrecision(invoice.getCurrency(), passed, failed, issues);
            if (!currencyValid) {
                metadataComplete = false;
            }
        }

        if (invoice.getSubtotal() == null) {
            metadataComplete = false;
            addFailure("REQUIRED_SUBTOTAL", "subtotal", IssueType.MISSING_REQUIRED_FIELD, IssueSeverity.ERROR,
                    "Invoice subtotal is missing.", true, failed, issues);
        }
        if (invoice.getGrandTotal() == null) {
            metadataComplete = false;
            addFailure("REQUIRED_GRAND_TOTAL", "grandTotal", IssueType.MISSING_REQUIRED_FIELD, IssueSeverity.ERROR,
                    "Invoice grand total is missing.", true, failed, issues);
        }

        if (metadataComplete && currencyValid) {
            passed.add(VerificationCheckResult.passed("REQUIRED_METADATA", "All required invoice header and total fields are present."));
        }
    }

    private boolean verifyCurrencyPrecision(
            String currencyCode,
            List<VerificationCheckResult> passed,
            List<VerificationCheckResult> failed,
            List<IssueDraft> issues
    ) {
        try {
            Currency currency = Currency.getInstance(currencyCode);
            int minorDigits = currency.getDefaultFractionDigits();
            if (minorDigits != SUPPORTED_MINOR_UNIT_SCALE) {
                addFailure(
                        "CURRENCY_MINOR_UNIT_PRECISION",
                        "currency",
                        IssueType.UNKNOWN_CURRENCY,
                        IssueSeverity.ERROR,
                        "Currency " + currencyCode + " uses " + minorDigits
                                + " decimal minor units, which exceeds or differs from the configured 2-decimal schema precision; manual review required.",
                        true,
                        failed,
                        issues
                );
                return false;
            }
            passed.add(VerificationCheckResult.passed("CURRENCY_VALID",
                    "Currency " + currencyCode + " is a valid 2-decimal ISO-4217 currency."));
            return true;
        } catch (IllegalArgumentException ex) {
            addFailure("CURRENCY_VALID", "currency", IssueType.UNKNOWN_CURRENCY, IssueSeverity.ERROR,
                    "Currency code '" + currencyCode + "' is not a valid ISO-4217 currency.", true, failed, issues);
            return false;
        }
    }

    private void verifyDates(
            Invoice invoice,
            List<VerificationCheckResult> passed,
            List<VerificationCheckResult> failed,
            List<IssueDraft> issues
    ) {
        if (invoice.getInvoiceDate() == null || invoice.getDueDate() == null) {
            return;
        }
        if (invoice.getDueDate().isBefore(invoice.getInvoiceDate())) {
            addFailure("DATE_CONSISTENCY", "dueDate", IssueType.INVALID_DATE_RANGE, IssueSeverity.ERROR,
                    "Due date (" + invoice.getDueDate() + ") precedes invoice date (" + invoice.getInvoiceDate() + ").",
                    true, failed, issues);
        } else {
            passed.add(VerificationCheckResult.passed("DATE_CONSISTENCY", "Due date is on or after invoice date."));
        }
    }

    private void verifyNonNegativeValues(
            Invoice invoice,
            List<InvoiceItem> items,
            List<VerificationCheckResult> passed,
            List<VerificationCheckResult> failed,
            List<IssueDraft> issues
    ) {
        boolean allValid = true;
        if (invoice.getGrandTotal() != null && invoice.getGrandTotal().compareTo(BigDecimal.ZERO) <= 0) {
            allValid = false;
            addFailure("NON_NEGATIVE_AMOUNTS", "grandTotal", IssueType.NEGATIVE_OR_ZERO_AMOUNT, IssueSeverity.ERROR,
                    "Grand total must be positive (possible credit note or extraction error): " + invoice.getGrandTotal().toPlainString(),
                    true, failed, issues);
        }
        if (invoice.getSubtotal() != null && invoice.getSubtotal().compareTo(BigDecimal.ZERO) < 0) {
            allValid = false;
            addFailure("NON_NEGATIVE_AMOUNTS", "subtotal", IssueType.NEGATIVE_OR_ZERO_AMOUNT, IssueSeverity.ERROR,
                    "Subtotal is negative: " + invoice.getSubtotal().toPlainString(),
                    true, failed, issues);
        }
        if (invoice.getTaxAmount() != null && invoice.getTaxAmount().compareTo(BigDecimal.ZERO) < 0) {
            allValid = false;
            addFailure("NON_NEGATIVE_AMOUNTS", "taxAmount", IssueType.NEGATIVE_OR_ZERO_AMOUNT, IssueSeverity.ERROR,
                    "Tax amount is negative: " + invoice.getTaxAmount().toPlainString(),
                    true, failed, issues);
        }

        for (InvoiceItem item : items) {
            if (item.getQuantity() != null && item.getQuantity().compareTo(BigDecimal.ZERO) <= 0) {
                allValid = false;
                addFailure("NON_NEGATIVE_AMOUNTS", "lineItems[" + item.getLineNumber() + "].quantity",
                        IssueType.NEGATIVE_OR_ZERO_AMOUNT, IssueSeverity.ERROR,
                        "Line " + item.getLineNumber() + " has non-positive quantity: " + item.getQuantity().toPlainString(),
                        true, failed, issues);
            }
            if (item.getUnitPrice() != null && item.getUnitPrice().compareTo(BigDecimal.ZERO) < 0) {
                allValid = false;
                addFailure("NON_NEGATIVE_AMOUNTS", "lineItems[" + item.getLineNumber() + "].unitPrice",
                        IssueType.NEGATIVE_OR_ZERO_AMOUNT, IssueSeverity.ERROR,
                        "Line " + item.getLineNumber() + " has negative unit price: " + item.getUnitPrice().toPlainString(),
                        true, failed, issues);
            }
            if (item.getLineTotal() != null && item.getLineTotal().compareTo(BigDecimal.ZERO) < 0) {
                allValid = false;
                addFailure("NON_NEGATIVE_AMOUNTS", "lineItems[" + item.getLineNumber() + "].lineTotal",
                        IssueType.NEGATIVE_OR_ZERO_AMOUNT, IssueSeverity.ERROR,
                        "Line " + item.getLineNumber() + " has negative line total: " + item.getLineTotal().toPlainString(),
                        true, failed, issues);
            }
        }

        if (allValid) {
            passed.add(VerificationCheckResult.passed("NON_NEGATIVE_AMOUNTS", "All present financial amounts and quantities are valid."));
        }
    }

    private void verifyLineItemArithmetic(
            List<InvoiceItem> items,
            Set<Integer> uncertainLineNumbers,
            List<VerificationCheckResult> passed,
            List<VerificationCheckResult> failed,
            List<VerificationCheckResult> warnings,
            List<VerificationCheckResult> notVerifiable,
            List<IssueDraft> issues
    ) {
        if (items.isEmpty()) {
            addFailure("LINE_ITEMS_PRESENT", "lineItems", IssueType.MISSING_REQUIRED_FIELD, IssueSeverity.ERROR,
                    "Invoice has no extracted line items to verify.", true, failed, issues);
            notVerifiable.add(VerificationCheckResult.notVerifiable("LINE_ITEM_ARITHMETIC",
                    "Line-item arithmetic could not be verified because no line items exist."));
            return;
        }

        BigDecimal tolerance = validationProperties.roundingTolerance();
        int verifiedLineCount = 0;
        int failedLineCount = 0;
        int notVerifiableLineCount = 0;
        int lumpSumLineCount = 0;
        int uncertainLineCount = 0;
        int linesWithVariance = 0;
        BigDecimal cumulativeSignedDrift = BigDecimal.ZERO;

        for (InvoiceItem item : items) {
            String fieldPrefix = "lineItems[" + item.getLineNumber() + "]";
            if (item.getLineTotal() == null) {
                failedLineCount++;
                notVerifiableLineCount++;
                addFailure("LINE_ITEM_ARITHMETIC", fieldPrefix + ".lineTotal", IssueType.MISSING_REQUIRED_FIELD, IssueSeverity.ERROR,
                        "Line " + item.getLineNumber() + " is missing lineTotal.", true, failed, issues);
                continue;
            }

            if (item.getQuantity() == null && item.getUnitPrice() == null) {
                notVerifiableLineCount++;
                if (isBlank(item.getDescription())) {
                    failedLineCount++;
                    addFailure("LINE_ITEM_ARITHMETIC", fieldPrefix, IssueType.MISSING_REQUIRED_FIELD, IssueSeverity.ERROR,
                            "Line " + item.getLineNumber() + " is missing description, quantity, and unitPrice.",
                            true, failed, issues);
                } else if (uncertainLineNumbers.contains(item.getLineNumber())) {
                    uncertainLineCount++;
                    failedLineCount++;
                    failed.add(VerificationCheckResult.failed(
                            "LINE_ITEM_ARITHMETIC",
                            "Line " + item.getLineNumber() + " ('" + item.getDescription()
                                    + "') has uncertain or unconfirmed missing quantity/unitPrice; cannot treat as confirmed lump-sum."
                    ));
                } else {
                    lumpSumLineCount++;
                    addWarning(
                            "LUMP_SUM_LINE_ITEM",
                            fieldPrefix,
                            IssueType.MISSING_REQUIRED_FIELD,
                            "Line " + item.getLineNumber() + " ('" + item.getDescription()
                                    + "') omitted quantity and unitPrice (treated as unverified lump-sum item; unit multiplication skipped).",
                            false,
                            warnings,
                            issues
                    );
                }
                continue;
            }

            if (item.getQuantity() == null || item.getUnitPrice() == null) {
                failedLineCount++;
                notVerifiableLineCount++;
                String missingField = item.getQuantity() == null ? "quantity" : "unitPrice";
                addFailure("LINE_ITEM_ARITHMETIC", fieldPrefix + "." + missingField, IssueType.MISSING_REQUIRED_FIELD, IssueSeverity.ERROR,
                        "Line " + item.getLineNumber() + " is missing " + missingField + "; quantity * unitPrice calculation is not verifiable.",
                        true, failed, issues);
                continue;
            }

            BigDecimal expected = item.getQuantity()
                    .multiply(item.getUnitPrice())
                    .setScale(SUPPORTED_MINOR_UNIT_SCALE, validationProperties.roundingMode());
            BigDecimal signedDiff = item.getLineTotal().subtract(expected);
            BigDecimal diff = signedDiff.abs();

            if (diff.compareTo(BigDecimal.ZERO) == 0) {
                verifiedLineCount++;
                continue;
            }

            if (diff.compareTo(tolerance) <= 0) {
                verifiedLineCount++;
                linesWithVariance++;
                cumulativeSignedDrift = cumulativeSignedDrift.add(signedDiff);
                addWarning("LINE_ITEM_ARITHMETIC", fieldPrefix + ".lineTotal", IssueType.ARITHMETIC_MISMATCH,
                        "Line " + item.getLineNumber() + " total (" + item.getLineTotal().toPlainString()
                                + ") differs slightly from quantity * unitPrice (" + expected.toPlainString()
                                + ") within rounding tolerance " + tolerance.toPlainString() + ".",
                        false, warnings, issues);
            } else {
                failedLineCount++;
                addFailure("LINE_ITEM_ARITHMETIC", fieldPrefix + ".lineTotal", IssueType.ARITHMETIC_MISMATCH, IssueSeverity.ERROR,
                        "Line " + item.getLineNumber() + " total (" + item.getLineTotal().toPlainString()
                                + ") does not equal quantity * unitPrice (" + expected.toPlainString() + ").",
                        true, failed, issues);
            }
        }

        if (linesWithVariance > 1 && cumulativeSignedDrift.abs().compareTo(tolerance) > 0) {
            failedLineCount++;
            addFailure(
                    "CUMULATIVE_ROUNDING_DRIFT",
                    "subtotal",
                    IssueType.ARITHMETIC_MISMATCH,
                    IssueSeverity.ERROR,
                    "Cumulative line-item rounding drift (" + cumulativeSignedDrift.abs().toPlainString()
                            + ") across " + linesWithVariance + " lines exceeds allowed rounding tolerance "
                            + tolerance.toPlainString() + ".",
                    true,
                    failed,
                    issues
            );
        }

        if (verifiedLineCount == items.size() && failedLineCount == 0 && notVerifiableLineCount == 0) {
            passed.add(VerificationCheckResult.passed("LINE_ITEM_ARITHMETIC",
                    "All " + items.size() + " line item totals match quantity * unitPrice."));
        } else if (notVerifiableLineCount > 0) {
            StringBuilder detail = new StringBuilder();
            detail.append(verifiedLineCount).append(" of ").append(items.size())
                    .append(" line item(s) arithmetically verified; ")
                    .append(notVerifiableLineCount).append(" line item(s) could not be verified via quantity * unitPrice");
            if (lumpSumLineCount > 0 || uncertainLineCount > 0) {
                detail.append(" (lump-sum: ").append(lumpSumLineCount)
                        .append(", uncertain/missing unit data: ").append(notVerifiableLineCount - lumpSumLineCount).append(')');
            }
            detail.append('.');
            notVerifiable.add(VerificationCheckResult.notVerifiable("LINE_ITEM_ARITHMETIC", detail.toString()));
        }
    }

    private void verifySubtotal(
            Invoice invoice,
            List<InvoiceItem> items,
            List<VerificationCheckResult> passed,
            List<VerificationCheckResult> failed,
            List<VerificationCheckResult> warnings,
            List<VerificationCheckResult> notVerifiable,
            List<IssueDraft> issues
    ) {
        if (invoice.getSubtotal() == null || items.isEmpty()) {
            notVerifiable.add(VerificationCheckResult.notVerifiable("SUBTOTAL_RECONCILIATION",
                    "Subtotal reconciliation skipped because subtotal or line items are missing."));
            return;
        }
        boolean anyMissingLineTotal = items.stream().anyMatch(item -> item.getLineTotal() == null);
        if (anyMissingLineTotal) {
            notVerifiable.add(VerificationCheckResult.notVerifiable("SUBTOTAL_RECONCILIATION",
                    "Subtotal reconciliation is not verifiable because one or more line items lack lineTotal."));
            return;
        }

        BigDecimal sumOfLines = items.stream()
                .map(InvoiceItem::getLineTotal)
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(SUPPORTED_MINOR_UNIT_SCALE, validationProperties.roundingMode());
        BigDecimal diff = invoice.getSubtotal().subtract(sumOfLines).abs();
        BigDecimal tolerance = validationProperties.roundingTolerance();

        if (diff.compareTo(BigDecimal.ZERO) == 0) {
            passed.add(VerificationCheckResult.passed("SUBTOTAL_RECONCILIATION",
                    "Subtotal matches sum of line item totals (" + sumOfLines.toPlainString() + ")."));
        } else if (diff.compareTo(tolerance) <= 0) {
            addWarning("SUBTOTAL_RECONCILIATION", "subtotal", IssueType.ARITHMETIC_MISMATCH,
                    "Subtotal (" + invoice.getSubtotal().toPlainString() + ") differs from line items sum ("
                            + sumOfLines.toPlainString() + ") within rounding tolerance " + tolerance.toPlainString() + ".",
                    false, warnings, issues);
        } else {
            addFailure("SUBTOTAL_RECONCILIATION", "subtotal", IssueType.ARITHMETIC_MISMATCH, IssueSeverity.ERROR,
                    "Subtotal (" + invoice.getSubtotal().toPlainString() + ") does not equal sum of line item totals ("
                            + sumOfLines.toPlainString() + ").",
                    true, failed, issues);
        }
    }

    private void verifyGrandTotal(
            Invoice invoice,
            List<VerificationCheckResult> passed,
            List<VerificationCheckResult> failed,
            List<VerificationCheckResult> warnings,
            List<VerificationCheckResult> notVerifiable,
            List<IssueDraft> issues
    ) {
        if (invoice.getSubtotal() == null || invoice.getGrandTotal() == null) {
            notVerifiable.add(VerificationCheckResult.notVerifiable("GRAND_TOTAL_RECONCILIATION",
                    "Grand total reconciliation skipped because subtotal or grandTotal is missing."));
            return;
        }

        if (invoice.getTaxAmount() == null) {
            addFailure("GRAND_TOTAL_RECONCILIATION", "taxAmount", IssueType.MISSING_REQUIRED_FIELD, IssueSeverity.ERROR,
                    "Tax amount is missing; explicit tax amount (including 0.00 for zero-tax invoices) must be confirmed before approval.",
                    true, failed, issues);
            return;
        }

        BigDecimal expectedGrandTotal = invoice.getSubtotal().add(invoice.getTaxAmount())
                .setScale(SUPPORTED_MINOR_UNIT_SCALE, validationProperties.roundingMode());
        BigDecimal diff = invoice.getGrandTotal().subtract(expectedGrandTotal).abs();
        BigDecimal tolerance = validationProperties.roundingTolerance();

        if (diff.compareTo(BigDecimal.ZERO) == 0) {
            passed.add(VerificationCheckResult.passed("GRAND_TOTAL_RECONCILIATION",
                    "Grand total equals subtotal + tax (" + expectedGrandTotal.toPlainString() + ")."));
        } else if (diff.compareTo(tolerance) <= 0) {
            addWarning("GRAND_TOTAL_RECONCILIATION", "grandTotal", IssueType.TAX_MISMATCH,
                    "Grand total (" + invoice.getGrandTotal().toPlainString() + ") differs from subtotal + tax ("
                            + expectedGrandTotal.toPlainString() + ") within rounding tolerance " + tolerance.toPlainString() + ".",
                    false, warnings, issues);
        } else {
            addFailure("GRAND_TOTAL_RECONCILIATION", "grandTotal", IssueType.TAX_MISMATCH, IssueSeverity.ERROR,
                    "Grand total (" + invoice.getGrandTotal().toPlainString() + ") does not equal subtotal + tax ("
                            + expectedGrandTotal.toPlainString() + ").",
                    true, failed, issues);
        }
    }

    private void addFailure(
            String checkName,
            String fieldName,
            IssueType issueType,
            IssueSeverity severity,
            String message,
            boolean blocksApproval,
            List<VerificationCheckResult> failed,
            List<IssueDraft> issues
    ) {
        failed.add(VerificationCheckResult.failed(checkName, message));
        issues.add(new IssueDraft(fieldName, issueType, severity, message, blocksApproval));
    }

    private void addWarning(
            String checkName,
            String fieldName,
            IssueType issueType,
            String message,
            boolean blocksApproval,
            List<VerificationCheckResult> warnings,
            List<IssueDraft> issues
    ) {
        warnings.add(VerificationCheckResult.warning(checkName, message));
        issues.add(new IssueDraft(fieldName, issueType, IssueSeverity.WARNING, message, blocksApproval));
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    public record IssueDraft(
            String fieldName,
            IssueType issueType,
            IssueSeverity severity,
            String message,
            boolean blocksApproval
    ) {
    }

    public record FinancialVerificationOutcome(
            List<VerificationCheckResult> passedChecks,
            List<VerificationCheckResult> failedChecks,
            List<VerificationCheckResult> warnings,
            List<VerificationCheckResult> notVerifiableChecks,
            List<IssueDraft> issues
    ) {
    }
}
