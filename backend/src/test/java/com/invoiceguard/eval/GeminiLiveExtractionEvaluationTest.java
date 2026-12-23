package com.invoiceguard.eval;

import com.invoiceguard.config.ExtractionProperties;
import com.invoiceguard.eval.ExtractionEvaluator.EvaluationReport;
import com.invoiceguard.service.extraction.ExtractionResponseParser;
import com.invoiceguard.service.extraction.PdfTextExtractionService;
import com.invoiceguard.service.extraction.SpringAiGeminiExtractionClient;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Live Google Gemini extraction evaluation against the golden dataset.
 * Excluded from ordinary unit tests; requires GEMINI_API_KEY (in environment or .env)
 * and is invoked explicitly via: {@code mvn test -Dgroups=llm-eval}
 */
@Tag("llm-eval")
@EnabledIf("isLiveEvalEnabled")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@ActiveProfiles("test")
class GeminiLiveExtractionEvaluationTest {

    @Autowired
    private PdfTextExtractionService pdfTextExtractionService;

    @Autowired
    private SpringAiGeminiExtractionClient extractionClient;

    @Autowired
    private ExtractionResponseParser responseParser;

    @Autowired
    private ExtractionProperties extractionProperties;

    @Value("${spring.ai.google.genai.chat.options.model:gemini-3.5-flash-lite}")
    private String configuredModel;

    static boolean isLiveEvalEnabled() {
        String groups = System.getProperty("surefire.groups", "");
        return groups.contains("llm-eval") && resolveGeminiApiKey() != null;
    }

    @DynamicPropertySource
    static void registerGeminiKey(DynamicPropertyRegistry registry) {
        String apiKey = resolveGeminiApiKey();
        if (apiKey != null) {
            registry.add("spring.ai.google.genai.api-key", () -> apiKey);
            registry.add("spring.ai.model.chat", () -> "google-genai");
            registry.add("spring.ai.chat.client.enabled", () -> "true");
        }
    }

    static String resolveGeminiApiKey() {
        String envKey = System.getenv("GEMINI_API_KEY");
        if (envKey != null && !envKey.isBlank()) {
            return envKey.trim();
        }
        for (Path candidate : List.of(Path.of(".env"), Path.of("..", ".env"))) {
            if (Files.isRegularFile(candidate)) {
                try {
                    for (String line : Files.readAllLines(candidate, StandardCharsets.UTF_8)) {
                        String trimmed = line.trim();
                        if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                            continue;
                        }
                        if (trimmed.startsWith("GEMINI_API_KEY=")) {
                            String value = trimmed.substring("GEMINI_API_KEY=".length()).trim();
                            if ((value.startsWith("\"") && value.endsWith("\""))
                                    || (value.startsWith("'") && value.endsWith("'"))) {
                                value = value.substring(1, value.length() - 1).trim();
                            }
                            if (!value.isEmpty()) {
                                return value;
                            }
                        }
                    }
                } catch (IOException ignored) {
                    // Ignore unreadable .env candidate
                }
            }
        }
        return null;
    }

    @Test
    void evaluateLiveGeminiExtractionAccuracy() throws Exception {
        GroundTruthDataset dataset = SyntheticInvoiceDatasetBuilder.loadDefaultDataset();
        ExtractionEvaluator evaluator = new ExtractionEvaluator(
                pdfTextExtractionService,
                extractionClient,
                responseParser,
                configuredModel
        );

        EvaluationReport report = evaluator.evaluate(dataset);
        Path reportDir = Path.of("target", "eval-reports");
        evaluator.writeReports(report, reportDir);

        System.out.println(evaluator.formatMarkdownReport(report));

        assertThat(report.totalInvoices()).isEqualTo(10);
        assertThat(report.successfulExtractions()).isGreaterThan(0);
    }
}
