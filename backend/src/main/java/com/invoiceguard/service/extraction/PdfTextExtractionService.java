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
    private static final String TRUNCATION_MARKER = "\n\n[... DOCUMENT TEXT TRUNCATED DUE TO LENGTH LIMIT ...]\n\n";

    private final ExtractionProperties extractionProperties;

    public PdfTextExtractionService(ExtractionProperties extractionProperties) {
        this.extractionProperties = extractionProperties;
    }

    public DocumentExtractionInput prepareInput(byte[] documentBytes, String contentType) {
        if (!"application/pdf".equals(contentType)) {
            return new DocumentExtractionInput(documentBytes, contentType, null, false, 1, 0, false);
        }

        try (PDDocument document = Loader.loadPDF(documentBytes)) {
            if (document.isEncrypted()) {
                throw new InvalidFileException("ENCRYPTED_PDF", "Encrypted PDF documents cannot be extracted.");
            }
            int pageCount = document.getNumberOfPages();
            if (pageCount > MAX_PDF_PAGES) {
                throw new InvalidFileException(
                        "PDF_PAGE_LIMIT_EXCEEDED",
                        "Uploaded PDF exceeds the maximum allowed page limit of " + MAX_PDF_PAGES + " pages."
                );
            }
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setStartPage(1);
            stripper.setEndPage(Math.min(pageCount, MAX_PDF_PAGES));
            String rawText = stripper.getText(document);
            String trimmed = rawText == null ? "" : rawText.trim();
            long nonWhitespaceChars = trimmed.chars().filter(ch -> !Character.isWhitespace(ch)).count();

            if (nonWhitespaceChars >= extractionProperties.minPdfTextNonWhitespaceChars()) {
                int maxChars = extractionProperties.maxPdfTextChars();
                boolean truncated = trimmed.length() > maxChars;
                String boundedText = truncated ? truncatePreservingHeadAndTail(trimmed, maxChars) : trimmed;
                if (truncated) {
                    log.info("PDF text length ({} chars) exceeded maxPdfTextChars ({}); preserved head and tail with truncation notice.",
                            trimmed.length(), maxChars);
                }
                return new DocumentExtractionInput(
                        documentBytes,
                        contentType,
                        boundedText,
                        true,
                        pageCount,
                        boundedText.length(),
                        truncated
                );
            }

            log.info("PDF contains minimal selectable text ({} non-whitespace chars); falling back to multimodal PDF input.",
                    nonWhitespaceChars);
            return new DocumentExtractionInput(documentBytes, contentType, null, false, pageCount, 0, false);
        } catch (InvalidPasswordException ex) {
            throw new InvalidFileException("ENCRYPTED_PDF", "Password-protected PDF documents cannot be extracted.");
        } catch (IOException ex) {
            log.warn("PDFBox failed to parse PDF document: {}", ex.getMessage());
            throw new InvalidFileException("CORRUPTED_PDF", "Uploaded PDF document is corrupted or unreadable.");
        }
    }

    private String truncatePreservingHeadAndTail(String text, int maxChars) {
        if (maxChars <= TRUNCATION_MARKER.length() + 16) {
            return text.substring(0, Math.min(text.length(), maxChars));
        }
        int budget = maxChars - TRUNCATION_MARKER.length();
        int headChars = (int) Math.floor(budget * 0.70d);
        int tailChars = budget - headChars;
        return text.substring(0, headChars)
                + TRUNCATION_MARKER
                + text.substring(text.length() - tailChars);
    }

    public record DocumentExtractionInput(
            byte[] documentBytes,
            String contentType,
            String extractedText,
            boolean textMode,
            int pageCount,
            int extractedCharCount,
            boolean truncated
    ) {
        public DocumentExtractionInput(
                byte[] documentBytes,
                String contentType,
                String extractedText,
                boolean textMode
        ) {
            this(
                    documentBytes,
                    contentType,
                    extractedText,
                    textMode,
                    1,
                    extractedText != null ? extractedText.length() : 0,
                    false
            );
        }
    }
}
