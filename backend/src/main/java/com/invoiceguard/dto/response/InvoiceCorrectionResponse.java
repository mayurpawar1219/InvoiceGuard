package com.invoiceguard.dto.response;

import java.util.List;

public record InvoiceCorrectionResponse(
        InvoiceDetailResponse invoice,
        List<InvoiceItemResponse> items,
        InvoiceVerificationResponse verification
) {
}