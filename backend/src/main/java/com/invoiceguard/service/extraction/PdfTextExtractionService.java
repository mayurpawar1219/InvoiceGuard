package com.invoiceguard.service.extraction;

import com.invoiceguard.config.ExtractionProperties;
import com.invoiceguard.exception.InvalidFileException;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.text.PDFTextStripper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.IOException;

@Service
public class PdfTextExtractionService {

    private static final Logger log = LoggerFactory.getLogger(PdfTextExtractionService.class);
    private static final int MAX_PDF_PAGES = 100;

    private final ExtractionProperties extractionProperties;

    public PdfTextExtractionService(ExtractionProperties extractionProperties) {
        this.extractionProperties = extractionProperties;
    }

    public DocumentExtractionInput prepareInput(byte[] documentBytes, String contentType) {
        if (!"application/pdf".equals(contentType)) {
            return new DocumentExtractionInput(documentBytes, contentType, null, false);
        }

        try (PDDocument document = Loader.loadPDF(documentBytes)) {
            if (document.isEncrypted()) {
                throw new InvalidFileException("ENCRYPTED_PDF", "Encrypted PDF documents cannot be extracted.");
            }
            if (document.getNumberOfPages() > MAX_PDF_PAGES) {
                throw new InvalidFileException(
                        "PDF_PAGE_LIMIT_EXCEEDED",
                        "Uploaded PDF exceeds the maximum allowed page limit of " + MAX_PDF_PAGES + " pages."
                );
            }
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setStartPage(1);
            stripper.setEndPage(Math.min(document.getNumberOfPages(), MAX_PDF_PAGES));
            String rawText = stripper.getText(document);
            String trimmed = rawText == null ? "" : rawText.trim();
            long nonWhitespaceChars = trimmed.chars().filter(ch -> !Character.isWhitespace(ch)).count();

            if (nonWhitespaceChars >= extractionProperties.minPdfTextNonWhitespaceChars()) {
                String cappedText = trimmed.length() > extractionProperties.maxPdfTextChars()
                        ? trimmed.substring(0, extractionProperties.maxPdfTextChars())
                        : trimmed;
                return new DocumentExtractionInput(documentBytes, contentType, cappedText, true);
            }

            log.info("PDF contains minimal selectable text ({} non-whitespace chars); falling back to multimodal PDF input.",
                    nonWhitespaceChars);
            return new DocumentExtractionInput(documentBytes, contentType, null, false);
        } catch (InvalidPasswordException ex) {
            throw new InvalidFileException("ENCRYPTED_PDF", "Password-protected PDF documents cannot be extracted.");
        } catch (IOException ex) {
            log.warn("PDFBox failed to parse PDF document: {}", ex.getMessage());
            throw new InvalidFileException("CORRUPTED_PDF", "Uploaded PDF document is corrupted or unreadable.");
        }
    }

    public record DocumentExtractionInput(
            byte[] documentBytes,
            String contentType,
            String extractedText,
            boolean textMode
    ) {
    }
}
