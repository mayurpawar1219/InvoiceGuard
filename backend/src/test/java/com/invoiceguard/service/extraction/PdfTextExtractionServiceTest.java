package com.invoiceguard.service.extraction;

import com.invoiceguard.config.ExtractionProperties;
import com.invoiceguard.exception.InvalidFileException;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PdfTextExtractionServiceTest {

    private final PdfTextExtractionService service = new PdfTextExtractionService(
            new ExtractionProperties(45, 40000, 40, new BigDecimal("0.75"), 4, 16)
    );

    @Test
    void extractsTextWhenPdfHasSelectableText() throws Exception {
        byte[] pdfBytes;
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                cs.newLineAtOffset(50, 700);
                cs.showText("Supplier: Acme Municipal Services Ltd Invoice Number: INV-2026-100 Total: 120.00 GBP");
                cs.endText();
            }
            doc.save(out);
            pdfBytes = out.toByteArray();
        }

        PdfTextExtractionService.DocumentExtractionInput input = service.prepareInput(pdfBytes, "application/pdf");

        assertThat(input.textMode()).isTrue();
        assertThat(input.extractedText()).contains("INV-2026-100");
    }

    @Test
    void fallsBackToMultimodalModeForScannedPdfWithoutSelectableText() throws Exception {
        byte[] blankPdfBytes;
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            doc.addPage(new PDPage());
            doc.save(out);
            blankPdfBytes = out.toByteArray();
        }

        PdfTextExtractionService.DocumentExtractionInput input = service.prepareInput(blankPdfBytes, "application/pdf");

        assertThat(input.textMode()).isFalse();
        assertThat(input.extractedText()).isNull();
    }

    @Test
    void rejectsCorruptedPdfWithoutSendingToGemini() {
        byte[] corrupted = "%PDF-1.7\ngarbage-corrupted-body".getBytes(StandardCharsets.UTF_8);

        assertThatThrownBy(() -> service.prepareInput(corrupted, "application/pdf"))
                .isInstanceOf(InvalidFileException.class)
                .hasFieldOrPropertyWithValue("errorCode", "CORRUPTED_PDF");
    }

    @Test
    void rejectsOversizedPageCountPdfBeforeSendingToGemini() throws Exception {
        byte[] oversizedPagesPdf;
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            for (int i = 0; i < 101; i++) {
                doc.addPage(new PDPage());
            }
            doc.save(out);
            oversizedPagesPdf = out.toByteArray();
        }

        assertThatThrownBy(() -> service.prepareInput(oversizedPagesPdf, "application/pdf"))
                .isInstanceOf(InvalidFileException.class)
                .hasFieldOrPropertyWithValue("errorCode", "PDF_PAGE_LIMIT_EXCEEDED");
    }

    @Test
    void capturesPageCountAndTruncatesPreservingHeadAndTailWhenOverLimit() throws Exception {
        PdfTextExtractionService smallLimitService = new PdfTextExtractionService(
                new ExtractionProperties(45, 220, 40, new BigDecimal("0.75"), 4, 16)
        );
        byte[] twoPagePdf;
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page1 = new PDPage();
            doc.addPage(page1);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page1)) {
                cs.beginText();
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 11);
                cs.newLineAtOffset(50, 700);
                cs.showText("HEAD_MARKER Supplier: Civic Works Ltd " + "X".repeat(180));
                cs.endText();
            }
            PDPage page2 = new PDPage();
            doc.addPage(page2);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page2)) {
                cs.beginText();
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 11);
                cs.newLineAtOffset(50, 700);
                cs.showText("TAIL_MARKER Grand Total: 999.00 GBP");
                cs.endText();
            }
            doc.save(out);
            twoPagePdf = out.toByteArray();
        }

        PdfTextExtractionService.DocumentExtractionInput input = smallLimitService.prepareInput(twoPagePdf, "application/pdf");

        assertThat(input.textMode()).isTrue();
        assertThat(input.pageCount()).isEqualTo(2);
        assertThat(input.truncated()).isTrue();
        assertThat(input.extractedText()).contains("HEAD_MARKER");
        assertThat(input.extractedText()).contains("TAIL_MARKER");
        assertThat(input.extractedText()).contains("DOCUMENT TEXT TRUNCATED");
        assertThat(input.extractedCharCount()).isEqualTo(input.extractedText().length());
    }
}
