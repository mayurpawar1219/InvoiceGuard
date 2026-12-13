package com.invoiceguard.dto.response;

public record InvoiceDashboardStatsResponse(
        long totalInvoices,
        long pendingReview,
        long approved,
        long rejected,
        long requiresAttention
) {
}