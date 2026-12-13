package com.invoiceguard.service.duplicate;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class InvoiceNormalizationServiceTest {

    private final InvoiceNormalizationService normalizationService = new InvoiceNormalizationService();

    @Test
    void normalizesVendorConservativelyPreservingMeaningfulPunctuation() {
        assertThat(normalizationService.normalizeVendorName("  Acme   Supplies & Co. "))
                .isEqualTo("ACME SUPPLIES & CO");
        assertThat(normalizationService.normalizeVendorName("A.B.C. Trading-UK Ltd."))
                .isEqualTo("A.B.C. TRADING-UK LTD");
        assertThat(normalizationService.normalizeVendorName("   ")).isNull();
        assertThat(normalizationService.normalizeVendorName(null)).isNull();
    }

    @Test
    void normalizesInvoiceNumberWhilePreservingRevisionSuffixes() {
        assertThat(normalizationService.normalizeInvoiceNumber(" #inv-2026-001 "))
                .isEqualTo("INV-2026-001");
        assertThat(normalizationService.normalizeInvoiceNumber("inv-2026-001-rev1"))
                .isEqualTo("INV-2026-001-REV1");
        assertThat(normalizationService.normalizeInvoiceNumber("INV-2026-001"))
                .isNotEqualTo(normalizationService.normalizeInvoiceNumber("INV-2026-001-REV1"));
    }

    @Test
    void detectsNfkcExpansionBeyondColumnLimitWithoutSilentTruncation() {
        // 60 occurrences of ligature 'ﬁ' (U+FB01) fit in 60 chars pre-NFKC, expand to 120 chars ('FI') post-NFKC (> 100)
        String expandingInvoiceNo = "\uFB01".repeat(60);
        InvoiceNormalizationService.NormalizationResult result =
                normalizationService.normalizeInvoiceNumberChecked(expandingInvoiceNo);

        assertThat(result.exceedsMaxLength()).isTrue();
        assertThat(result.actualLength()).isEqualTo(120);
        assertThat(result.maxLength()).isEqualTo(100);
        assertThat(result.normalizedValue()).isNull();
    }
}
