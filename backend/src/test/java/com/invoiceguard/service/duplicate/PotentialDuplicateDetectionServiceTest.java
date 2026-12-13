package com.invoiceguard.service.duplicate;

import com.invoiceguard.dto.response.PotentialDuplicateReference;
import com.invoiceguard.entity.Invoice;
import com.invoiceguard.repository.InvoiceRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PotentialDuplicateDetectionServiceTest {

    @Mock
    private InvoiceRepository invoiceRepository;

    private final InvoiceNormalizationService normalizationService = new InvoiceNormalizationService();

    @Test
    void detectsSameVendorSameNumberAndExcludesSelfOrMismatchedIdentity() {
        PotentialDuplicateDetectionService service =
                new PotentialDuplicateDetectionService(invoiceRepository, normalizationService);

        Invoice target = invoice(10L, "Acme Supplies Ltd.", "INV-2026-01");
        Invoice matchingOther = invoice(11L, "acme supplies ltd", " #inv-2026-01 ");

        when(invoiceRepository.findByNormalizedVendorNameAndNormalizedInvoiceNumberAndArchivedFalse("ACME SUPPLIES LTD", "INV-2026-01"))
                .thenReturn(List.of(target, matchingOther));

        List<PotentialDuplicateReference> found = service.findPotentialDuplicates(target);
        assertThat(found).extracting(PotentialDuplicateReference::invoiceId).containsExactly(11L);

        // Same vendor with different invoice number -> queried key differs -> empty
        Invoice sameVendorDiffNum = invoice(12L, "Acme Supplies Ltd.", "INV-2026-02");
        when(invoiceRepository.findByNormalizedVendorNameAndNormalizedInvoiceNumberAndArchivedFalse("ACME SUPPLIES LTD", "INV-2026-02"))
                .thenReturn(List.of(sameVendorDiffNum));
        assertThat(service.findPotentialDuplicates(sameVendorDiffNum)).isEmpty();

        // Different vendor with same invoice number -> queried key differs -> empty
        Invoice diffVendorSameNum = invoice(13L, "Beta Traders Ltd.", "INV-2026-01");
        when(invoiceRepository.findByNormalizedVendorNameAndNormalizedInvoiceNumberAndArchivedFalse("BETA TRADERS LTD", "INV-2026-01"))
                .thenReturn(List.of(diffVendorSameNum));
        assertThat(service.findPotentialDuplicates(diffVendorSameNum)).isEmpty();
    }

    private Invoice invoice(Long id, String vendor, String number) {
        Invoice inv = Invoice.createUploaded("doc-" + id + ".pdf", "path/" + id, "application/pdf", 500L, String.valueOf(id).repeat(64).substring(0, 64));
        inv.applyExtraction(vendor, normalizationService.normalizeVendorName(vendor),
                number, normalizationService.normalizeInvoiceNumber(number),
                LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 30), "GBP",
                new BigDecimal("100.00"), new BigDecimal("20.00"), new BigDecimal("120.00"));
        ReflectionTestUtils.setField(inv, "id", id);
        return inv;
    }
}