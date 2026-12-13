package com.invoiceguard.service.invoice;

import com.invoiceguard.entity.AuditLog;
import com.invoiceguard.entity.Invoice;
import com.invoiceguard.enums.AuditAction;
import com.invoiceguard.repository.AuditLogRepository;
import com.invoiceguard.repository.InvoiceRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class InvoicePersistenceService {

    private static final String SYSTEM_ACTOR = "SYSTEM";

    private final InvoiceRepository invoiceRepository;
    private final AuditLogRepository auditLogRepository;

    public InvoicePersistenceService(InvoiceRepository invoiceRepository, AuditLogRepository auditLogRepository) {
        this.invoiceRepository = invoiceRepository;
        this.auditLogRepository = auditLogRepository;
    }

    @Transactional
    public Invoice createUploadedInvoice(
            String originalFileName,
            String storedFilePath,
            String contentType,
            long fileSizeBytes,
            String fileSha256
    ) {
        Invoice invoice = Invoice.createUploaded(
                originalFileName,
                storedFilePath,
                contentType,
                fileSizeBytes,
                fileSha256
        );
        Invoice saved = invoiceRepository.saveAndFlush(invoice);
        auditLogRepository.save(AuditLog.record(
                saved,
                AuditAction.UPLOADED,
                null,
                "verificationStatus=" + saved.getVerificationStatus()
                        + ", reviewStatus=" + saved.getReviewStatus()
                        + ", sha256=" + saved.getFileSha256(),
                SYSTEM_ACTOR
        ));
        return saved;
    }
}
