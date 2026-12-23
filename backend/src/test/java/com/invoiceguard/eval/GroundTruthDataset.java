package com.invoiceguard.eval;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Ground-truth dataset schema for automated LLM extraction evaluation.
 */
public record GroundTruthDataset(
        String datasetName,
        String description,
        List<GroundTruthCase> cases
) {
    public record GroundTruthCase(
            String id,
            String category,
            String contentType,
            String expectedMode,
            ExpectedInvoice expected
    ) {
    }

    public record ExpectedInvoice(
            String vendorName,
            String invoiceNumber,
            LocalDate invoiceDate,
            LocalDate dueDate,
            String currency,
            BigDecimal subtotal,
            BigDecimal taxAmount,
            BigDecimal grandTotal,
            List<ExpectedLineItem> lineItems
    ) {
    }

    public record ExpectedLineItem(
            int lineNumber,
            String description,
            BigDecimal quantity,
            BigDecimal unitPrice,
            BigDecimal lineTotal
    ) {
    }
}
