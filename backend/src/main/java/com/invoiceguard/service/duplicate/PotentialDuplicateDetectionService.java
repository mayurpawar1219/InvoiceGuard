package com.invoiceguard.service.duplicate;

import com.invoiceguard.dto.response.PotentialDuplicateReference;
import com.invoiceguard.entity.Invoice;
import com.invoiceguard.repository.InvoiceRepository;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class PotentialDuplicateDetectionService {

    private final InvoiceRepository invoiceRepository;
    private final InvoiceNormalizationService normalizationService;

    public PotentialDuplicateDetectionService(
            InvoiceRepository invoiceRepository,
            InvoiceNormalizationService normalizationService
    ) {
        this.invoiceRepository = invoiceRepository;
        this.normalizationService = normalizationService;
    }

    public List<PotentialDuplicateReference> findPotentialDuplicates(Invoice invoice) {
        String normalizedVendor = invoice.getNormalizedVendorName() != null
                ? invoice.getNormalizedVendorName()
                : normalizationService.normalizeVendorName(invoice.getVendorName());
        String normalizedNumber = invoice.getNormalizedInvoiceNumber() != null
                ? invoice.getNormalizedInvoiceNumber()
                : normalizationService.normalizeInvoiceNumber(invoice.getInvoiceNumber());

        if (normalizedVendor == null || normalizedNumber == null) {
            return List.of();
        }

        return invoiceRepository
                .findByNormalizedVendorNameAndNormalizedInvoiceNumberAndArchivedFalse(normalizedVendor, normalizedNumber)
                .stream()
                .filter(candidate -> !candidate.getId().equals(invoice.getId()))
                .map(candidate -> new PotentialDuplicateReference(
                        candidate.getId(),
                        candidate.getOriginalFileName(),
                        candidate.getVendorName(),
                        candidate.getInvoiceNumber(),
                        candidate.getGrandTotal(),
                        candidate.getCreatedAt()
                ))
                .toList();
    }
}
