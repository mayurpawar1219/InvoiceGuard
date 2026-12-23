package com.invoiceguard.eval;

import com.invoiceguard.eval.GroundTruthDataset.ExpectedInvoice;
import com.invoiceguard.eval.GroundTruthDataset.ExpectedLineItem;
import com.invoiceguard.eval.GroundTruthDataset.GroundTruthCase;
import com.invoiceguard.service.extraction.ExtractionResponseParser;
import com.invoiceguard.service.extraction.ExtractionResponseParser.ParsedExtraction;
import com.invoiceguard.service.extraction.ExtractionResponseParser.ParsedLineItem;
import com.invoiceguard.service.extraction.InvoiceExtractionClient;
import com.invoiceguard.service.extraction.InvoiceExtractionClient.RawExtractionResponse;
import com.invoiceguard.service.extraction.PdfTextExtractionService;
import com.invoiceguard.service.extraction.PdfTextExtractionService.DocumentExtractionInput;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Evaluates actual LLM invoice extraction accuracy, line-item precision/recall/F1,
 * null/abstention behavior, hallucination rate, failure rate, and latency against
 * a fixed ground-truth dataset.
 */
public class ExtractionEvaluator {

    private static final List<String> HEADER_FIELDS = List.of(
            "vendorName",
            "invoiceNumber",
            "invoiceDate",
            "dueDate",
            "currency",
            "subtotal",
            "taxAmount",
            "grandTotal"
    );

    private final PdfTextExtractionService pdfTextExtractionService;
    private final InvoiceExtractionClient extractionClient;
    private final ExtractionResponseParser responseParser;
    private final String modelName;

    public ExtractionEvaluator(
            PdfTextExtractionService pdfTextExtractionService,
            InvoiceExtractionClient extractionClient,
            ExtractionResponseParser responseParser,
            String modelName
    ) {
        this.pdfTextExtractionService = pdfTextExtractionService;
        this.extractionClient = extractionClient;
        this.responseParser = responseParser;
        this.modelName = modelName;
    }

    public EvaluationReport evaluate(GroundTruthDataset dataset) throws IOException {
        Map<String, Integer> fieldMatches = new LinkedHashMap<>();
        Map<String, Integer> fieldTotals = new LinkedHashMap<>();
        for (String field : HEADER_FIELDS) {
            fieldMatches.put(field, 0);
            fieldTotals.put(field, 0);
        }

        int totalInvoices = dataset.cases().size();
        int successfulExtractions = 0;
        int failedExtractions = 0;
        int totalExpectedNullFields = 0;
        int correctlyAbstainedNullFields = 0;
        int hallucinatedNullFields = 0;
        int totalExpectedLineItems = 0;
        int totalExtractedLineItems = 0;
        int matchedLineItems = 0;
        long totalLatencyMillis = 0L;

        List<CaseResult> caseResults = new ArrayList<>();

        for (GroundTruthCase testCase : dataset.cases()) {
            byte[] documentBytes = SyntheticInvoiceDatasetBuilder.renderDocumentBytes(testCase);
            long startNanos = System.nanoTime();
            try {
                DocumentExtractionInput input = pdfTextExtractionService.prepareInput(documentBytes, testCase.contentType());
                RawExtractionResponse raw = extractionClient.extract(input);
                ParsedExtraction parsed = responseParser.parseAndValidate(raw.rawJson());
                long latencyMillis = (System.nanoTime() - startNanos) / 1_000_000L;
                totalLatencyMillis += latencyMillis;
                successfulExtractions++;

                ExpectedInvoice expected = testCase.expected();
                Map<String, Boolean> fieldCorrectness = evaluateHeaderFields(expected, parsed);
                for (String field : HEADER_FIELDS) {
                    fieldTotals.put(field, fieldTotals.get(field) + 1);
                    if (Boolean.TRUE.equals(fieldCorrectness.get(field))) {
                        fieldMatches.put(field, fieldMatches.get(field) + 1);
                    }
                }

                NullAbstentionStats nullStats = evaluateNullAbstention(expected, parsed);
                totalExpectedNullFields += nullStats.expectedNulls();
                correctlyAbstainedNullFields += nullStats.correctlyAbstained();
                hallucinatedNullFields += nullStats.hallucinated();

                int expectedItems = expected.lineItems().size();
                int extractedItems = parsed.lineItems().size();
                int matchedItems = countMatchedLineItems(expected.lineItems(), parsed.lineItems());
                totalExpectedLineItems += expectedItems;
                totalExtractedLineItems += extractedItems;
                matchedLineItems += matchedItems;

                boolean allHeaderMatched = fieldCorrectness.values().stream().allMatch(Boolean::booleanValue);
                boolean allItemsMatched = matchedItems == expectedItems && extractedItems == expectedItems;

                caseResults.add(new CaseResult(
                        testCase.id(),
                        testCase.category(),
                        raw.extractionMode(),
                        true,
                        null,
                        latencyMillis,
                        fieldCorrectness,
                        matchedItems,
                        expectedItems,
                        extractedItems,
                        allHeaderMatched && allItemsMatched
                ));
            } catch (RuntimeException ex) {
                long latencyMillis = (System.nanoTime() - startNanos) / 1_000_000L;
                totalLatencyMillis += latencyMillis;
                failedExtractions++;
                caseResults.add(new CaseResult(
                        testCase.id(),
                        testCase.category(),
                        testCase.expectedMode(),
                        false,
                        ex.getClass().getSimpleName() + ": " + ex.getMessage(),
                        latencyMillis,
                        Map.of(),
                        0,
                        testCase.expected().lineItems().size(),
                        0,
                        false
                ));
            }
        }

        Map<String, FieldAccuracy> fieldAccuracies = new LinkedHashMap<>();
        for (String field : HEADER_FIELDS) {
            int matched = fieldMatches.get(field);
            int total = fieldTotals.get(field);
            double accuracy = total == 0 ? 0.0 : (double) matched / total;
            fieldAccuracies.put(field, new FieldAccuracy(matched, total, accuracy));
        }

        double linePrecision = totalExtractedLineItems == 0 ? 0.0 : (double) matchedLineItems / totalExtractedLineItems;
        double lineRecall = totalExpectedLineItems == 0 ? 0.0 : (double) matchedLineItems / totalExpectedLineItems;
        double lineF1 = (linePrecision + lineRecall) == 0.0
                ? 0.0
                : (2.0 * linePrecision * lineRecall) / (linePrecision + lineRecall);

        double nullAbstentionAccuracy = totalExpectedNullFields == 0
                ? 1.0
                : (double) correctlyAbstainedNullFields / totalExpectedNullFields;
        double hallucinationRate = totalExpectedNullFields == 0
                ? 0.0
                : (double) hallucinatedNullFields / totalExpectedNullFields;
        double failureRate = totalInvoices == 0 ? 0.0 : (double) failedExtractions / totalInvoices;
        double avgLatencyMillis = totalInvoices == 0 ? 0.0 : (double) totalLatencyMillis / totalInvoices;

        return new EvaluationReport(
                dataset.datasetName(),
                modelName,
                Instant.now().toString(),
                totalInvoices,
                successfulExtractions,
                failedExtractions,
                failureRate,
                avgLatencyMillis,
                fieldAccuracies,
                new LineItemMetrics(matchedLineItems, totalExtractedLineItems, totalExpectedLineItems, linePrecision, lineRecall, lineF1),
                new AbstentionMetrics(totalExpectedNullFields, correctlyAbstainedNullFields, hallucinatedNullFields, nullAbstentionAccuracy, hallucinationRate),
                List.copyOf(caseResults)
        );
    }

    public String formatMarkdownReport(EvaluationReport report) {
        StringBuilder sb = new StringBuilder();
        sb.append("# InvoiceGuard LLM Extraction Evaluation Report\n\n");
        sb.append("- **Dataset:** `").append(report.datasetName()).append("`\n");
        sb.append("- **Model:** `").append(report.modelName()).append("`\n");
        sb.append("- **Evaluated At (UTC):** `").append(report.evaluatedAt()).append("`\n\n");

        sb.append("## Overall Results\n\n");
        sb.append("| Metric | Value |\n");
        sb.append("| :--- | :--- |\n");
        sb.append("| Total Invoices Tested | ").append(report.totalInvoices()).append(" |\n");
        sb.append("| Successful Extractions | ").append(report.successfulExtractions()).append(" |\n");
        sb.append("| Failed Extractions | ").append(report.failedExtractions()).append(" |\n");
        sb.append(String.format(Locale.ROOT, "| Extraction Failure Rate | %.2f%% |\n", report.extractionFailureRate() * 100.0));
        sb.append(String.format(Locale.ROOT, "| Average Extraction Latency | %.1f ms |\n", report.averageLatencyMillis()));
        sb.append(String.format(Locale.ROOT, "| Null / Abstention Accuracy | %.2f%% (%d/%d) |\n",
                report.abstentionMetrics().nullAbstentionAccuracy() * 100.0,
                report.abstentionMetrics().correctlyAbstained(),
                report.abstentionMetrics().expectedNullFields()));
        sb.append(String.format(Locale.ROOT, "| Hallucination Rate (on null fields) | %.2f%% (%d/%d) |\n\n",
                report.abstentionMetrics().hallucinationRate() * 100.0,
                report.abstentionMetrics().hallucinatedFields(),
                report.abstentionMetrics().expectedNullFields()));

        sb.append("## Field-Level Accuracy (Successful Extractions)\n\n");
        sb.append("| Field | Matched | Evaluated | Accuracy |\n");
        sb.append("| :--- | :---: | :---: | :---: |\n");
        for (Map.Entry<String, FieldAccuracy> entry : report.fieldAccuracies().entrySet()) {
            FieldAccuracy fa = entry.getValue();
            sb.append(String.format(Locale.ROOT, "| `%s` | %d | %d | %.2f%% |\n",
                    entry.getKey(), fa.matched(), fa.totalEvaluated(), fa.accuracy() * 100.0));
        }

        LineItemMetrics lm = report.lineItemMetrics();
        sb.append("\n## Line-Item Metrics\n\n");
        sb.append("| Metric | Value |\n");
        sb.append("| :--- | :--- |\n");
        sb.append("| Matched Line Items | ").append(lm.matchedItems()).append(" |\n");
        sb.append("| Total Extracted Line Items | ").append(lm.extractedItems()).append(" |\n");
        sb.append("| Total Expected Line Items | ").append(lm.expectedItems()).append(" |\n");
        sb.append(String.format(Locale.ROOT, "| Precision | %.4f (%.2f%%) |\n", lm.precision(), lm.precision() * 100.0));
        sb.append(String.format(Locale.ROOT, "| Recall | %.4f (%.2f%%) |\n", lm.recall(), lm.recall() * 100.0));
        sb.append(String.format(Locale.ROOT, "| F1 Score | %.4f (%.2f%%) |\n\n", lm.f1Score(), lm.f1Score() * 100.0));

        sb.append("## Per-Invoice Case Breakdown\n\n");
        sb.append("| Case ID | Category | Mode | Status | Latency | Line Items (Matched/Extracted/Expected) | Exact Match |\n");
        sb.append("| :--- | :--- | :--- | :---: | :---: | :---: | :---: |\n");
        for (CaseResult c : report.cases()) {
            sb.append(String.format(Locale.ROOT, "| `%s` | %s | `%s` | %s | %d ms | %d / %d / %d | %s |\n",
                    c.id(),
                    c.category(),
                    c.extractionMode(),
                    c.succeeded() ? "OK" : "FAILED (" + c.errorMessage() + ")",
                    c.latencyMillis(),
                    c.matchedLineItems(),
                    c.extractedLineItems(),
                    c.expectedLineItems(),
                    c.exactMatch() ? "PASS" : "DIFF"));
        }
        return sb.toString();
    }

    public void writeReports(EvaluationReport report, Path outputDir) throws IOException {
        Files.createDirectories(outputDir);
        Files.writeString(outputDir.resolve("llm-eval-report.md"), formatMarkdownReport(report), StandardCharsets.UTF_8);
        JsonMapper mapper = JsonMapper.builder()
                .enable(SerializationFeature.INDENT_OUTPUT)
                .build();
        Files.writeString(outputDir.resolve("llm-eval-report.json"), mapper.writeValueAsString(report), StandardCharsets.UTF_8);
    }

    private Map<String, Boolean> evaluateHeaderFields(ExpectedInvoice expected, ParsedExtraction actual) {
        Map<String, Boolean> results = new LinkedHashMap<>();
        results.put("vendorName", stringsEqualNormalized(expected.vendorName(), actual.vendorName()));
        results.put("invoiceNumber", stringsEqualNormalized(expected.invoiceNumber(), actual.invoiceNumber()));
        results.put("invoiceDate", Objects.equals(expected.invoiceDate(), actual.invoiceDate()));
        results.put("dueDate", Objects.equals(expected.dueDate(), actual.dueDate()));
        results.put("currency", stringsEqualNormalized(expected.currency(), actual.currency()));
        results.put("subtotal", decimalsEqual(expected.subtotal(), actual.subtotal()));
        results.put("taxAmount", decimalsEqual(expected.taxAmount(), actual.taxAmount()));
        results.put("grandTotal", decimalsEqual(expected.grandTotal(), actual.grandTotal()));
        return results;
    }

    private NullAbstentionStats evaluateNullAbstention(ExpectedInvoice expected, ParsedExtraction actual) {
        int expectedNulls = 0;
        int abstained = 0;
        int hallucinated = 0;

        Object[][] pairs = new Object[][]{
                {expected.vendorName(), actual.vendorName()},
                {expected.invoiceNumber(), actual.invoiceNumber()},
                {expected.invoiceDate(), actual.invoiceDate()},
                {expected.dueDate(), actual.dueDate()},
                {expected.currency(), actual.currency()},
                {expected.subtotal(), actual.subtotal()},
                {expected.taxAmount(), actual.taxAmount()},
                {expected.grandTotal(), actual.grandTotal()}
        };
        for (Object[] pair : pairs) {
            if (pair[0] == null) {
                expectedNulls++;
                if (pair[1] == null) {
                    abstained++;
                } else {
                    hallucinated++;
                }
            }
        }
        return new NullAbstentionStats(expectedNulls, abstained, hallucinated);
    }

    private int countMatchedLineItems(List<ExpectedLineItem> expectedItems, List<ParsedLineItem> actualItems) {
        boolean[] usedActual = new boolean[actualItems.size()];
        int matches = 0;
        for (ExpectedLineItem expected : expectedItems) {
            int matchedIdx = -1;
            for (int i = 0; i < actualItems.size(); i++) {
                if (usedActual[i]) {
                    continue;
                }
                ParsedLineItem actual = actualItems.get(i);
                if (actual.lineNumber() == expected.lineNumber() && lineItemFieldsMatch(expected, actual)) {
                    matchedIdx = i;
                    break;
                }
            }
            if (matchedIdx < 0) {
                for (int i = 0; i < actualItems.size(); i++) {
                    if (usedActual[i]) {
                        continue;
                    }
                    if (lineItemFieldsMatch(expected, actualItems.get(i))) {
                        matchedIdx = i;
                        break;
                    }
                }
            }
            if (matchedIdx >= 0) {
                usedActual[matchedIdx] = true;
                matches++;
            }
        }
        return matches;
    }

    private boolean lineItemFieldsMatch(ExpectedLineItem expected, ParsedLineItem actual) {
        return stringsEqualNormalized(expected.description(), actual.description())
                && decimalsEqual(expected.quantity(), actual.quantity())
                && decimalsEqual(expected.unitPrice(), actual.unitPrice())
                && decimalsEqual(expected.lineTotal(), actual.lineTotal());
    }

    private boolean stringsEqualNormalized(String expected, String actual) {
        if (expected == null && actual == null) {
            return true;
        }
        if (expected == null || actual == null) {
            return false;
        }
        return normalizeWhitespace(expected).equalsIgnoreCase(normalizeWhitespace(actual));
    }

    private String normalizeWhitespace(String input) {
        return input.trim().replaceAll("\\s+", " ");
    }

    private boolean decimalsEqual(BigDecimal expected, BigDecimal actual) {
        if (expected == null && actual == null) {
            return true;
        }
        if (expected == null || actual == null) {
            return false;
        }
        return expected.compareTo(actual) == 0;
    }

    private record NullAbstentionStats(int expectedNulls, int correctlyAbstained, int hallucinated) {
    }

    public record FieldAccuracy(int matched, int totalEvaluated, double accuracy) {
    }

    public record LineItemMetrics(
            int matchedItems,
            int extractedItems,
            int expectedItems,
            double precision,
            double recall,
            double f1Score
    ) {
    }

    public record AbstentionMetrics(
            int expectedNullFields,
            int correctlyAbstained,
            int hallucinatedFields,
            double nullAbstentionAccuracy,
            double hallucinationRate
    ) {
    }

    public record CaseResult(
            String id,
            String category,
            String extractionMode,
            boolean succeeded,
            String errorMessage,
            long latencyMillis,
            Map<String, Boolean> fieldCorrectness,
            int matchedLineItems,
            int expectedLineItems,
            int extractedLineItems,
            boolean exactMatch
    ) {
    }

    public record EvaluationReport(
            String datasetName,
            String modelName,
            String evaluatedAt,
            int totalInvoices,
            int successfulExtractions,
            int failedExtractions,
            double extractionFailureRate,
            double averageLatencyMillis,
            Map<String, FieldAccuracy> fieldAccuracies,
            LineItemMetrics lineItemMetrics,
            AbstentionMetrics abstentionMetrics,
            List<CaseResult> cases
    ) {
    }
}
