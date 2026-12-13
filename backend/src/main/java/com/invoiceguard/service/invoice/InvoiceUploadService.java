package com.invoiceguard.service.invoice;

import com.invoiceguard.dto.response.InvoiceUploadResponse;
import com.invoiceguard.entity.Invoice;
import com.invoiceguard.exception.DuplicateDocumentException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.sql.SQLException;

/**
 * Non-transactional orchestrator for invoice upload.
 * File I/O and compensating disk cleanup execute outside the database transaction
 * so a rolled-back persistence failure never interferes with file cleanup.
 */
@Service
public class InvoiceUploadService {

    private static final Logger log = LoggerFactory.getLogger(InvoiceUploadService.class);

    private final FileValidationService fileValidationService;
    private final DocumentStorageService documentStorageService;
    private final InvoicePersistenceService invoicePersistenceService;

    public InvoiceUploadService(
            FileValidationService fileValidationService,
            DocumentStorageService documentStorageService,
            InvoicePersistenceService invoicePersistenceService
    ) {
        this.fileValidationService = fileValidationService;
        this.documentStorageService = documentStorageService;
        this.invoicePersistenceService = invoicePersistenceService;
    }

    public InvoiceUploadResponse upload(MultipartFile file) {
        FileValidationService.ValidatedFile validated = fileValidationService.validate(file);
        DocumentStorageService.StoredDocument stored = documentStorageService.store(file, validated.canonicalExtension());

        try {
            Invoice saved = invoicePersistenceService.createUploadedInvoice(
                    validated.originalFileName(),
                    stored.relativeStoragePath(),
                    validated.contentType(),
                    stored.sizeBytes(),
                    stored.sha256Hex()
            );
            log.info("Uploaded invoice id={}, contentType={}, sizeBytes={}, sha256={}",
                    saved.getId(), saved.getContentType(), saved.getFileSizeBytes(), saved.getFileSha256());
            return InvoiceUploadResponse.from(saved);
        } catch (DataIntegrityViolationException ex) {
            documentStorageService.deleteQuietly(stored.relativeStoragePath());
            if (isDuplicateConstraintViolation(ex)) {
                throw new DuplicateDocumentException(
                        "An active invoice with identical document content (SHA-256) already exists."
                );
            }
            throw ex;
        } catch (RuntimeException ex) {
            documentStorageService.deleteQuietly(stored.relativeStoragePath());
            throw ex;
        }
    }

    private boolean isDuplicateConstraintViolation(Throwable throwable) {
        Throwable current = throwable;
        while (current != null) {
            if (current instanceof SQLException sqlEx && sqlEx.getErrorCode() == 1062) {
                String msg = sqlEx.getMessage();
                if (msg == null || msg.contains("uq_invoices_active_sha256") || msg.contains("active_file_sha256")) {
                    return true;
                }
            }
            String message = current.getMessage();
            if (message != null && (message.contains("uq_invoices_active_sha256")
                    || message.contains("active_file_sha256"))) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }
}
