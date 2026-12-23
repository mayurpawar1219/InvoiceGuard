package com.invoiceguard.eval;

import com.invoiceguard.config.ExtractionProperties;
import com.invoiceguard.eval.ExtractionEvaluator.EvaluationReport;
import com.invoiceguard.eval.GroundTruthDataset.ExpectedInvoice;
import com.invoiceguard.eval.GroundTruthDataset.ExpectedLineItem;
import com.invoiceguard.eval.GroundTruthDataset.GroundTruthCase;
import com.invoiceguard.exception.AiExtractionException;
import com.invoiceguard.exception.AiExtractionException.FailureCategory;
import com.invoiceguard.service.extraction.ExtractionResponseParser;
import com.invoiceguard.service.extraction.InvoiceExtractionClient;
import com.invoiceguard.service.extraction.PdfTextExtractionService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/**
 * Offline unit tests for {@link ExtractionEvaluator} and {@link SyntheticInvoiceDatasetBuilder}.
 * Requires no GEMINI_API_KEY and makes zero external API calls.
 */
class ExtractionEvaluatorUnitTest {

    private final ExtractionProperties properties = new ExtractionProperties(
            45, 40000, 40, new BigDecimal("0.75"), 4, 16
    );
    private final PdfTextExtractionService pdfService = new PdfTextExtractionService(properties);
    private final ExtractionResponseParser parser = new ExtractionResponseParser(properties);
    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    @Test
    void goldenDatasetRendersAllSevenCasesAndRoutesTextVsMultimodalModes() throws Exception {
        GroundTruthDataset dataset = SyntheticInvoiceDatasetBuilder.loadDefaultDataset();

        assertThat(dataset.cases()).hasSize(10);
        for (GroundTruthCase testCase : dataset.cases()) {
            byte[] docBytes = SyntheticInvoiceDatasetBuilder.renderDocumentBytes(testCase);
            assertThat(docBytes).isNotEmpty();

            PdfTextExtractionService.DocumentExtractionInput input =
                    pdfService.prepareInput(docBytes, testCase.contentType());
            String actualMode = input.textMode() ? "PDF_TEXT" : "MULTIMODAL_DOCUMENT";
            assertThat(actualMode).isEqualTo(testCase.expectedMode());
        }
    }

    @Test
    void evaluatorScoresPerfectExtractionWithFullAccuracyAndZeroHallucinations(@TempDir Path tempDir) throws Exception {
        GroundTruthDataset dataset = SyntheticInvoiceDatasetBuilder.loadDefaultDataset();
        Map<String, String> responsesByTextMarker = new LinkedHashMap<>();
        for (GroundTruthCase c : dataset.cases()) {
            responsesByTextMarker.put(c.expected().invoiceNumber(), toExtractorJson(c.expected()));
        }

        InvoiceExtractionClient stubClient = input -> {
            if (!input.textMode()) {
                return new InvoiceExtractionClient.RawExtractionResponse(
                        responsesByTextMarker.get("SSW-88412"),
                        "MULTIMODAL_DOCUMENT"
                );
            }
            for (Map.Entry<String, String> entry : responsesByTextMarker.entrySet()) {
                if (input.extractedText().contains(entry.getKey())) {
                    return new InvoiceExtractionClient.RawExtractionResponse(entry.getValue(), "PDF_TEXT");
                }
            }
            throw new IllegalStateException("Unexpected input");
        };

        ExtractionEvaluator evaluator = new ExtractionEvaluator(pdfService, stubClient, parser, "stub-perfect-model");
        EvaluationReport report = evaluator.evaluate(dataset);
        evaluator.writeReports(report, tempDir);

        assertThat(report.totalInvoices()).isEqualTo(10);
        assertThat(report.successfulExtractions()).isEqualTo(10);
        assertThat(report.failedExtractions()).isZero();
        assertThat(report.extractionFailureRate()).isZero();
        assertThat(report.fieldAccuracies().values())
                .allSatisfy(fa -> assertThat(fa.accuracy()).isEqualTo(1.0));
        assertThat(report.lineItemMetrics().precision()).isEqualTo(1.0);
        assertThat(report.lineItemMetrics().recall()).isEqualTo(1.0);
        assertThat(report.lineItemMetrics().f1Score()).isEqualTo(1.0);
        assertThat(report.abstentionMetrics().expectedNullFields()).isEqualTo(4);
        assertThat(report.abstentionMetrics().nullAbstentionAccuracy()).isEqualTo(1.0);
        assertThat(report.abstentionMetrics().hallucinationRate()).isZero();

        assertThat(Files.exists(tempDir.resolve("llm-eval-report.md"))).isTrue();
        assertThat(Files.exists(tempDir.resolve("llm-eval-report.json"))).isTrue();
        String markdown = evaluator.formatMarkdownReport(report);
        assertThat(markdown).contains("stub-perfect-model", "Total Invoices Tested | 10");
    }

    @Test
    void evaluatorMeasuresHallucinationsLineItemF1AndExtractionFailures() throws Exception {
        GroundTruthDataset fullDataset = SyntheticInvoiceDatasetBuilder.loadDefaultDataset();
        GroundTruthDataset subset = new GroundTruthDataset(
                "subset-test",
                "Subset for hallucination/failure metrics",
                List.of(
                        fullDataset.cases().get(0), // 2 expected line items
                        fullDataset.cases().get(2), // 2 expected nulls (dueDate, taxAmount)
                        fullDataset.cases().get(3)  // simulated provider failure
                )
        );

        InvoiceExtractionClient imperfectClient = input -> {
            if (input.extractedText().contains("NGS-2026-1001")) {
                // Return 1 matching item + 1 wrong item (precision=0.5, recall=0.5, F1=0.5)
                String json = """
                        {
                          "vendorName": "Northgate Civic Supplies Ltd",
                          "invoiceNumber": "NGS-2026-1001",
                          "invoiceDate": "2026-11-10",
                          "dueDate": "2026-12-10",
                          "currency": "GBP",
                          "subtotal": "205.00",
                          "taxAmount": "41.00",
                          "grandTotal": "246.00",
                          "lineItems": [
                            {"lineNumber": 1, "description": "Recycled A4 Paper Boxes", "quantity": "10.0000", "unitPrice": "12.5000", "lineTotal": "125.00", "isLumpSum": false},
                            {"lineNumber": 2, "description": "Wrong Item", "quantity": "2.0000", "unitPrice": "40.0000", "lineTotal": "80.00", "isLumpSum": false}
                          ],
                          "uncertainFields": []
                        }
                        """;
                return new InvoiceExtractionClient.RawExtractionResponse(json, "PDF_TEXT");
            }
            if (input.extractedText().contains("CPM-2026-044")) {
                // Hallucinate taxAmount="0.00" instead of null, abstain on dueDate=null (50% hallucination)
                String json = """
                        {
                          "vendorName": "Cedar Park Maintenance",
                          "invoiceNumber": "CPM-2026-044",
                          "invoiceDate": "2026-11-15",
                          "dueDate": null,
                          "currency": "GBP",
                          "subtotal": "180.00",
                          "taxAmount": "0.00",
                          "grandTotal": "180.00",
                          "lineItems": [
                            {"lineNumber": 1, "description": "Groundskeeping Service", "quantity": "3.0000", "unitPrice": "60.0000", "lineTotal": "180.00", "isLumpSum": false}
                          ],
                          "uncertainFields": []
                        }
                        """;
                return new InvoiceExtractionClient.RawExtractionResponse(json, "PDF_TEXT");
            }
            throw new AiExtractionException(FailureCategory.TIMEOUT, "Simulated timeout");
        };

        ExtractionEvaluator evaluator = new ExtractionEvaluator(pdfService, imperfectClient, parser, "stub-imperfect-model");
        EvaluationReport report = evaluator.evaluate(subset);

        assertThat(report.totalInvoices()).isEqualTo(3);
        assertThat(report.successfulExtractions()).isEqualTo(2);
        assertThat(report.failedExtractions()).isEqualTo(1);
        assertThat(report.extractionFailureRate()).isCloseTo(1.0 / 3.0, within(0.001));
        assertThat(report.abstentionMetrics().expectedNullFields()).isEqualTo(2);
        assertThat(report.abstentionMetrics().correctlyAbstained()).isEqualTo(1);
        assertThat(report.abstentionMetrics().hallucinatedFields()).isEqualTo(1);
        assertThat(report.abstentionMetrics().nullAbstentionAccuracy()).isCloseTo(0.5, within(0.001));
        assertThat(report.abstentionMetrics().hallucinationRate()).isCloseTo(0.5, within(0.001));
        // Total extracted items: 2 + 1 = 3; expected items (successful): 2 + 1 = 3; matched: 1 + 1 = 2
        assertThat(report.lineItemMetrics().precision()).isCloseTo(2.0 / 3.0, within(0.001));
        assertThat(report.lineItemMetrics().recall()).isCloseTo(2.0 / 3.0, within(0.001));
        assertThat(report.lineItemMetrics().f1Score()).isCloseTo(2.0 / 3.0, within(0.001));
    }

    private String toExtractorJson(ExpectedInvoice inv) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("vendorName", inv.vendorName());
        payload.put("invoiceNumber", inv.invoiceNumber());
        payload.put("invoiceDate", inv.invoiceDate() != null ? inv.invoiceDate().toString() : null);
        payload.put("dueDate", inv.dueDate() != null ? inv.dueDate().toString() : null);
        payload.put("currency", inv.currency());
        payload.put("subtotal", inv.subtotal() != null ? inv.subtotal().toPlainString() : null);
        payload.put("taxAmount", inv.taxAmount() != null ? inv.taxAmount().toPlainString() : null);
        payload.put("grandTotal", inv.grandTotal() != null ? inv.grandTotal().toPlainString() : null);

        List<Map<String, Object>> items = inv.lineItems().stream().map((ExpectedLineItem li) -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("lineNumber", li.lineNumber());
            m.put("description", li.description());
            m.put("quantity", li.quantity() != null ? li.quantity().toPlainString() : null);
            m.put("unitPrice", li.unitPrice() != null ? li.unitPrice().toPlainString() : null);
            m.put("lineTotal", li.lineTotal() != null ? li.lineTotal().toPlainString() : null);
            m.put("isLumpSum", false);
            return m;
        }).toList();
        payload.put("lineItems", items);
        payload.put("uncertainFields", List.of());
        return jsonMapper.writeValueAsString(payload);
    }
}
