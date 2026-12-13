package com.invoiceguard.service.invoice;

import com.invoiceguard.config.StorageProperties;
import com.invoiceguard.exception.InvalidFileException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.util.unit.DataSize;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileValidationServiceTest {

    private FileValidationService service;

    @BeforeEach
    void setUp() {
        service = new FileValidationService(new StorageProperties("./storage/test", DataSize.ofBytes(1024)));
    }

    @Test
    void acceptsValidPdfWithPdfMagicBytes() {
        byte[] pdfBytes = "%PDF-1.7\n1 0 obj\n".getBytes(StandardCharsets.US_ASCII);
        MockMultipartFile file = new MockMultipartFile("file", "path/to/council_bill.pdf", "application/pdf", pdfBytes);

        FileValidationService.ValidatedFile validated = service.validate(file);

        assertThat(validated.originalFileName()).isEqualTo("council_bill.pdf");
        assertThat(validated.canonicalExtension()).isEqualTo("pdf");
        assertThat(validated.contentType()).isEqualTo("application/pdf");
        assertThat(validated.fileSizeBytes()).isEqualTo(pdfBytes.length);
    }

    @Test
    void acceptsValidJpegAndPngImages() {
        byte[] jpgBytes = new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0x00, 0x10};
        MockMultipartFile jpg = new MockMultipartFile("file", "scan.jpeg", "image/jpeg", jpgBytes);
        FileValidationService.ValidatedFile validatedJpg = service.validate(jpg);
        assertThat(validatedJpg.canonicalExtension()).isEqualTo("jpg");
        assertThat(validatedJpg.contentType()).isEqualTo("image/jpeg");

        byte[] pngBytes = new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00};
        MockMultipartFile png = new MockMultipartFile("file", "scan.png", "image/png", pngBytes);
        FileValidationService.ValidatedFile validatedPng = service.validate(png);
        assertThat(validatedPng.canonicalExtension()).isEqualTo("png");
        assertThat(validatedPng.contentType()).isEqualTo("image/png");
    }

    @Test
    void rejectsEmptyFile() {
        MockMultipartFile empty = new MockMultipartFile("file", "empty.pdf", "application/pdf", new byte[0]);

        assertThatThrownBy(() -> service.validate(empty))
                .isInstanceOf(InvalidFileException.class)
                .hasFieldOrPropertyWithValue("errorCode", "EMPTY_FILE");
    }

    @Test
    void rejectsOversizedFile() {
        byte[] oversized = new byte[1025];
        System.arraycopy("%PDF-".getBytes(StandardCharsets.US_ASCII), 0, oversized, 0, 5);
        MockMultipartFile file = new MockMultipartFile("file", "large.pdf", "application/pdf", oversized);

        assertThatThrownBy(() -> service.validate(file))
                .isInstanceOf(InvalidFileException.class)
                .hasFieldOrPropertyWithValue("errorCode", "FILE_TOO_LARGE");
    }

    @Test
    void rejectsUnsupportedExtension() {
        MockMultipartFile txt = new MockMultipartFile("file", "notes.txt", "text/plain", "hello".getBytes(StandardCharsets.UTF_8));

        assertThatThrownBy(() -> service.validate(txt))
                .isInstanceOf(InvalidFileException.class)
                .hasFieldOrPropertyWithValue("errorCode", "UNSUPPORTED_FILE_TYPE");
    }

    @Test
    void rejectsInvalidMagicSignatureEvenWithPdfExtension() {
        MockMultipartFile spoofed = new MockMultipartFile("file", "fake.pdf", "application/pdf", "not a pdf".getBytes(StandardCharsets.UTF_8));

        assertThatThrownBy(() -> service.validate(spoofed))
                .isInstanceOf(InvalidFileException.class)
                .hasFieldOrPropertyWithValue("errorCode", "INVALID_FILE_SIGNATURE");
    }

    @Test
    void rejectsExtensionAndSignatureMismatch() {
        byte[] pngBytes = new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};
        MockMultipartFile mismatched = new MockMultipartFile("file", "disguised.pdf", "application/pdf", pngBytes);

        assertThatThrownBy(() -> service.validate(mismatched))
                .isInstanceOf(InvalidFileException.class)
                .hasFieldOrPropertyWithValue("errorCode", "FILE_SIGNATURE_MISMATCH");
    }

    @Test
    void stripsControlCharactersFromOriginalFilename() {
        byte[] pdfBytes = "%PDF-1.7\n1 0 obj\n".getBytes(StandardCharsets.US_ASCII);
        MockMultipartFile file = new MockMultipartFile("file", "bill\r\n\0-2026.pdf", "application/pdf", pdfBytes);

        FileValidationService.ValidatedFile validated = service.validate(file);

        assertThat(validated.originalFileName()).isEqualTo("bill-2026.pdf");
    }

    @Test
    void rejectsInvalidMimeTypeAndExecutableDisguisedAsPdfAndPreservesSafeSpecialChars() {
        byte[] pdfBytes = "%PDF-1.7\n1 0 obj\n".getBytes(StandardCharsets.US_ASCII);
        MockMultipartFile badMime = new MockMultipartFile("file", "invoice.pdf", "text/html", pdfBytes);
        assertThatThrownBy(() -> service.validate(badMime))
                .isInstanceOf(InvalidFileException.class)
                .hasFieldOrPropertyWithValue("errorCode", "UNSUPPORTED_MEDIA_TYPE");

        byte[] exeBytes = new byte[]{'M', 'Z', (byte) 0x90, 0x00, 0x03, 0x00, 0x00, 0x00};
        MockMultipartFile disguisedExe = new MockMultipartFile("file", "payload.pdf", "application/pdf", exeBytes);
        assertThatThrownBy(() -> service.validate(disguisedExe))
                .isInstanceOf(InvalidFileException.class)
                .hasFieldOrPropertyWithValue("errorCode", "INVALID_FILE_SIGNATURE");

        MockMultipartFile specialName = new MockMultipartFile(
                "file", "../../unsafe/Smith & Co (Q4) #12!.pdf", "application/pdf", pdfBytes);
        FileValidationService.ValidatedFile validated = service.validate(specialName);
        assertThat(validated.originalFileName()).isEqualTo("Smith & Co (Q4) #12!.pdf");
    }
}
