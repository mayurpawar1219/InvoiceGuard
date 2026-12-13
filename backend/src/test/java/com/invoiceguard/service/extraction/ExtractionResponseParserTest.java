package com.invoiceguard.service.extraction;

import com.invoiceguard.config.ExtractionProperties;
import com.invoiceguard.enums.IssueType;
import com.invoiceguard.exception.AiExtractionException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExtractionResponseParserTest {

    private ExtractionResponseParser parser;

    @BeforeEach
    void setUp() {
        parser = new ExtractionResponseParser(new ExtractionProperties(45, 40000, 40, new BigDecimal("0.75"), 4, 16));
    }

    @Test
    void parsesValidJsonIncludingMarkdownFences() {
        String json = """
                ```json
                {
                  "vendorName": "Acme Supplies Ltd.",
                  "invoiceNumber": "INV-2026-001",
                  "invoiceDate": "2026-12-01",
                  "dueDate": "2026-12-31",
                  "currency": "GBP",
                  "subtotal": "100.00",
                  "taxAmount": "20.00",
                  "grandTotal": "120.00",
                  "lineItems": [
                    {
                      "lineNumber": 1,
                      "description": "Office Paper",
                      "quantity": "10",
                      "unitPrice": "10.00",
                      "lineTotal": "100.00"
                    }
                  ],
                  "uncertainFields": []
                }
                ```
                """;

        ExtractionResponseParser.ParsedExtraction parsed = parser.parseAndValidate(json);

        assertThat(parsed.vendorName()).isEqualTo("Acme Supplies Ltd.");
        assertThat(parsed.invoiceNumber()).isEqualTo("INV-2026-001");
        assertThat(parsed.invoiceDate()).isEqualTo(LocalDate.of(2026, 12, 1));
        assertThat(parsed.currency()).isEqualTo("GBP");
        assertThat(parsed.grandTotal()).isEqualByComparingTo("120.00");
        assertThat(parsed.lineItems()).hasSize(1);
        assertThat(parsed.issues()).isEmpty();
    }

    @Test
    void extractsJsonObjectWrappedInExplanatoryProse() {
        String proseWrapped = """
                Here is the extracted invoice data (note a math discrepancy on line 1):
                ```json
                {
                  "vendorName": "Civic Lighting Systems Ltd",
                  "invoiceNumber": "INV-CL-99",
                  "invoiceDate": "2026-12-02",
                  "dueDate": "2027-01-02",
                  "currency": "GBP",
                  "subtotal": "900.00",
                  "taxAmount": "180.00",
                  "grandTotal": "1150.00",
                  "lineItems": [
                    {
                      "lineNumber": 1,
                      "description": "LED Column",
                      "quantity": "4",
                      "unitPrice": "250.00",
                      "lineTotal": "900.00",
                      "isLumpSum": false
                    }
                  ],
                  "uncertainFields": []
                }
                ```
                Note: lineTotal 900.00 differs from 4 * 250.00.
                """;

        ExtractionResponseParser.ParsedExtraction parsed = parser.parseAndValidate(proseWrapped);

        assertThat(parsed.vendorName()).isEqualTo("Civic Lighting Systems Ltd");
        assertThat(parsed.grandTotal()).isEqualByComparingTo("1150.00");
        assertThat(parsed.lineItems()).hasSize(1);
    }

    @Test
    void rejectsMalformedJsonAndNonObjectJsonStructures() {
        assertThatThrownBy(() -> parser.parseAndValidate("{not valid json"))
                .isInstanceOf(AiExtractionException.class)
                .extracting(ex -> ((AiExtractionException) ex).getCategory())
                .isEqualTo(AiExtractionException.FailureCategory.INVALID_RESPONSE);

        assertThatThrownBy(() -> parser.parseAndValidate("[1, 2, 3]"))
                .isInstanceOf(AiExtractionException.class)
                .extracting(ex -> ((AiExtractionException) ex).getCategory())
                .isEqualTo(AiExtractionException.FailureCategory.INVALID_RESPONSE);
    }

    @Test
    void preservesNullsAndCreatesIssuesForMissingInvalidDatesAmountsAndLowConfidence() {
        String json = """
                {
                  "vendorName": null,
                  "invoiceNumber": "INV-404",
                  "invoiceDate": "31/99/2026",
                  "dueDate": null,
                  "currency": null,
                  "subtotal": "not-a-number",
                  "taxAmount": "12.345",
                  "grandTotal": null,
                  "lineItems": [],
                  "uncertainFields": [
                    {
                      "fieldName": "invoiceNumber",
                      "confidence": 0.42,
                      "reason": "Smudged ink over last digit"
                    }
                  ]
                }
                """;

        ExtractionResponseParser.ParsedExtraction parsed = parser.parseAndValidate(json);

        assertThat(parsed.vendorName()).isNull();
        assertThat(parsed.invoiceDate()).isNull();
        assertThat(parsed.currency()).isNull();
        assertThat(parsed.subtotal()).isNull();
        assertThat(parsed.taxAmount()).isNull();
        assertThat(parsed.grandTotal()).isNull();
        assertThat(parsed.issues()).extracting(ExtractionResponseParser.ExtractionIssueSpec::issueType)
                .contains(
                        IssueType.MISSING_REQUIRED_FIELD,
                        IssueType.UNKNOWN_CURRENCY,
                        IssueType.UNCERTAIN_EXTRACTION
                );
    }

    @Test
    void flagsOversizedInvoiceNumberInsteadOfSilentlyTruncating() {
        String oversizedInvoiceNumber = "INV-" + "9".repeat(120);
        String json = """
                {
                  "vendorName": "Acme Ltd",
                  "invoiceNumber": "%s",
                  "invoiceDate": "2026-12-01",
                  "currency": "GBP",
                  "subtotal": "10.00",
                  "taxAmount": "0.00",
                  "grandTotal": "10.00",
                  "lineItems": [
                    {"lineNumber": 1, "description": "Fee", "quantity": "1", "unitPrice": "10.00", "lineTotal": "10.00"}
                  ]
                }
                """.formatted(oversizedInvoiceNumber);

        ExtractionResponseParser.ParsedExtraction parsed = parser.parseAndValidate(json);

        assertThat(parsed.invoiceNumber()).isNull();
        assertThat(parsed.issues()).anyMatch(i ->
                "invoiceNumber".equals(i.fieldName())
                        && i.issueType() == IssueType.UNCERTAIN_EXTRACTION
                        && i.blocksApproval());
    }

    @Test
    void flagsMissingQuantityAndUnitPriceWhenExplicitlyNotLumpSum() {
        String json = """
                {
                  "vendorName": "Acme Ltd",
                  "invoiceNumber": "INV-808",
                  "invoiceDate": "2026-12-01",
                  "currency": "GBP",
                  "subtotal": "100.00",
                  "taxAmount": "20.00",
                  "grandTotal": "120.00",
                  "lineItems": [
                    {"lineNumber": 1, "description": "Timber Planks", "quantity": null, "unitPrice": null, "lineTotal": "100.00", "isLumpSum": false}
                  ]
                }
                """;

        ExtractionResponseParser.ParsedExtraction parsed = parser.parseAndValidate(json);

        assertThat(parsed.issues()).anyMatch(i ->
                "lineItems[1]".equals(i.fieldName())
                        && i.issueType() == IssueType.UNCERTAIN_EXTRACTION
                        && i.blocksApproval());
    }
}
