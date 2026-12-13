package com.invoiceguard.service.invoice;

import com.invoiceguard.dto.response.InvoiceUploadResponse;
import com.invoiceguard.entity.Invoice;
import com.invoiceguard.exception.DuplicateDocumentException;
import com.invoiceguard.exception.StorageException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.mock.web.MockMultipartFile;

import java.sql.SQLException;
import java.sql.SQLIntegrityConstraintViolationException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class InvoiceUploadServiceTest {

    @Mock
    private FileValidationService fileValidationService;

    @Mock
    private DocumentStorageService documentStorageService;

    @Mock
    private InvoicePersistenceService invoicePersistenceService;

    @InjectMocks
    private InvoiceUploadService uploadService;

    @Test
    void deletesStoredFileAndThrowsDuplicateDocumentWhenActiveSha256Collides() {
        MockMultipartFile file = new MockMultipartFile("file", "bill.pdf", "application/pdf", "%PDF-1.7".getBytes());
        when(fileValidationService.validate(file))
                .thenReturn(new FileValidationService.ValidatedFile("bill.pdf", "pdf", "application/pdf", 8L));
        when(documentStorageService.store(file, "pdf"))
                .thenReturn(new DocumentStorageService.StoredDocument("2026/12/uuid.pdf", "a".repeat(64), 8L));
        when(invoicePersistenceService.createUploadedInvoice(anyString(), anyString(), anyString(), anyLong(), anyString()))
                .thenThrow(new DataIntegrityViolationException("Duplicate",
                        new SQLIntegrityConstraintViolationException("Duplicate entry for key 'invoices.uq_invoices_active_sha256'", "23000", 1062)));

        assertThatThrownBy(() -> uploadService.upload(file))
                .isInstanceOf(DuplicateDocumentException.class);

        verify(documentStorageService).deleteQuietly("2026/12/uuid.pdf");
    }

    @Test
    void doesNotMisclassifyNonDuplicateSqlState23000AsDuplicateDocument() {
        MockMultipartFile file = new MockMultipartFile("file", "bill.pdf", "application/pdf", "%PDF-1.7".getBytes());
        when(fileValidationService.validate(file))
                .thenReturn(new FileValidationService.ValidatedFile("bill.pdf", "pdf", "application/pdf", 8L));
        when(documentStorageService.store(file, "pdf"))
                .thenReturn(new DocumentStorageService.StoredDocument("2026/12/uuid-check.pdf", "d".repeat(64), 8L));
        when(invoicePersistenceService.createUploadedInvoice(anyString(), anyString(), anyString(), anyLong(), anyString()))
                .thenThrow(new DataIntegrityViolationException("Check constraint",
                        new SQLException("Check constraint 'chk_invoices_file_size_positive' is violated.", "23000", 3819)));

        assertThatThrownBy(() -> uploadService.upload(file))
                .isInstanceOf(DataIntegrityViolationException.class);

        verify(documentStorageService).deleteQuietly("2026/12/uuid-check.pdf");
    }

    @Test
    void deletesStoredFileWhenUnexpectedPersistenceErrorOccurs() {
        MockMultipartFile file = new MockMultipartFile("file", "bill.pdf", "application/pdf", "%PDF-1.7".getBytes());
        when(fileValidationService.validate(file))
                .thenReturn(new FileValidationService.ValidatedFile("bill.pdf", "pdf", "application/pdf", 8L));
        when(documentStorageService.store(file, "pdf"))
                .thenReturn(new DocumentStorageService.StoredDocument("2026/12/uuid2.pdf", "b".repeat(64), 8L));
        when(invoicePersistenceService.createUploadedInvoice(anyString(), anyString(), anyString(), anyLong(), anyString()))
                .thenThrow(new IllegalStateException("DB connection dropped"));

        assertThatThrownBy(() -> uploadService.upload(file))
                .isInstanceOf(IllegalStateException.class);

        verify(documentStorageService).deleteQuietly("2026/12/uuid2.pdf");
    }

    @Test
    void propagatesStorageFailureWithoutPersistingInvoice() {
        MockMultipartFile file = new MockMultipartFile("file", "bill.pdf", "application/pdf", "%PDF-1.7".getBytes());
        when(fileValidationService.validate(file))
                .thenReturn(new FileValidationService.ValidatedFile("bill.pdf", "pdf", "application/pdf", 8L));
        when(documentStorageService.store(file, "pdf"))
                .thenThrow(new StorageException("Disk full"));

        assertThatThrownBy(() -> uploadService.upload(file))
                .isInstanceOf(StorageException.class);

        verify(invoicePersistenceService, never()).createUploadedInvoice(any(), any(), any(), anyLong(), any());
    }

    @Test
    void returnsResponseWhenPersistenceSucceeds() {
        MockMultipartFile file = new MockMultipartFile("file", "bill.pdf", "application/pdf", "%PDF-1.7".getBytes());
        Invoice persisted = Invoice.createUploaded("bill.pdf", "2026/12/uuid.pdf", "application/pdf", 8L, "c".repeat(64));

        when(fileValidationService.validate(file))
                .thenReturn(new FileValidationService.ValidatedFile("bill.pdf", "pdf", "application/pdf", 8L));
        when(documentStorageService.store(file, "pdf"))
                .thenReturn(new DocumentStorageService.StoredDocument("2026/12/uuid.pdf", "c".repeat(64), 8L));
        when(invoicePersistenceService.createUploadedInvoice("bill.pdf", "2026/12/uuid.pdf", "application/pdf", 8L, "c".repeat(64)))
                .thenReturn(persisted);

        InvoiceUploadResponse response = uploadService.upload(file);

        assertThat(response.originalFileName()).isEqualTo("bill.pdf");
        verify(documentStorageService, never()).deleteQuietly(anyString());
    }
}
