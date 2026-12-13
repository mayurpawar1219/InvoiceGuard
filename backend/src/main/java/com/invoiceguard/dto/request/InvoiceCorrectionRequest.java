package com.invoiceguard.dto.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

public record InvoiceCorrectionRequest(
        Long expectedVersion,
        @Size(max = 255, message = "vendorName must not exceed 255 characters.")
        String vendorName,
        @Size(max = 100, message = "invoiceNumber must not exceed 100 characters.")
        String invoiceNumber,
        LocalDate invoiceDate,
        LocalDate dueDate,
        @Size(max = 16, message = "currency must not exceed 16 characters.")
        String currency,
        @Digits(integer = 17, fraction = 2, message = "subtotal must have at most 17 integer digits and 2 decimal places.")
        BigDecimal subtotal,
        @Digits(integer = 17, fraction = 2, message = "taxAmount must have at most 17 integer digits and 2 decimal places.")
        BigDecimal taxAmount,
        @Digits(integer = 17, fraction = 2, message = "grandTotal must have at most 17 integer digits and 2 decimal places.")
        BigDecimal grandTotal,
        @Size(max = 500, message = "lineItems must not exceed 500 items.")
        List<@Valid LineItemCorrectionRequest> lineItems,
        @Size(max = 500, message = "correctionReason must not exceed 500 characters.")
        String correctionReason,
        @Size(max = 120, message = "performedBy must not exceed 120 characters.")
        String performedBy
) {
}