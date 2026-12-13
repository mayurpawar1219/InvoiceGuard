package com.invoiceguard.dto.response;

import java.math.BigDecimal;
import java.time.Instant;

public record PotentialDuplicateReference(
        Long invoiceId,
        String originalFileName,
        String vendorName,
        String invoiceNumber,
        BigDecimal grandTotal,
        Instant createdAt
) {
}
