package com.invoiceguard.service.extraction;

import com.invoiceguard.config.ExtractionProperties;
import com.invoiceguard.dto.response.InvoiceExtractionResponse.UncertainFieldMetadata;
import com.invoiceguard.enums.IssueSeverity;
import com.invoiceguard.enums.IssueType;
import com.invoiceguard.exception.AiExtractionException;
import com.invoiceguard.exception.AiExtractionException.FailureCategory;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Currency;
import java.util.List;
import java.util.Locale;

@Service
public class ExtractionResponseParser {

    private final JsonMapper jsonMapper;
    private final ExtractionProperties extractionProperties;

    public ExtractionResponseParser(ExtractionProperties extractionProperties) {
        this.jsonMapper = JsonMapper.builder().build();
        this.extractionProperties = extractionProperties;
    }

    public ParsedExtraction parseAndValidate(String rawResponse) {
        String cleanedJson = extractJsonPayload(rawResponse);
        JsonNode root;
        try {
            root = jsonMapper.readTree(cleanedJson);
        } catch (JacksonException ex) {
            throw new AiExtractionException(FailureCategory.INVALID_RESPONSE, "Gemini returned malformed JSON.", ex);
        }

        if (root == null || !root.isObject()) {
            throw new AiExtractionException(FailureCategory.INVALID_RESPONSE, "Gemini extraction payload must be a JSON object.");
        }

        List<ExtractionIssueSpec> issues = new ArrayList<>();
        List<UncertainFieldMetadata> uncertainMetadata = new ArrayList<>();

        String vendorName = readLengthCheckedText(root.get("vendorName"), "vendorName", 255, issues);
        if (vendorName == null && issues.stream().noneMatch(i -> "vendorName".equals(i.fieldName()))) {
            issues.add(new ExtractionIssueSpec("vendorName", IssueType.MISSING_REQUIRED_FIELD, IssueSeverity.ERROR,
                    "Vendor name could not be extracted from the invoice.", true));
        }

        String invoiceNumber = readLengthCheckedText(root.get("invoiceNumber"), "invoiceNumber", 100, issues);
        if (invoiceNumber == null && issues.stream().noneMatch(i -> "invoiceNumber".equals(i.fieldName()))) {
            issues.add(new ExtractionIssueSpec("invoiceNumber", IssueType.MISSING_REQUIRED_FIELD, IssueSeverity.ERROR,
                    "Invoice number could not be extracted from the invoice.", true));
        }

        LocalDate invoiceDate = parseOptionalDate(root.get("invoiceDate"), "invoiceDate", true, issues);
        LocalDate dueDate = parseOptionalDate(root.get("dueDate"), "dueDate", false, issues);
        String currency = parseCurrency(root.get("currency"), issues);

        BigDecimal subtotal = parseMonetaryTotal(root.get("subtotal"), "subtotal", true, issues);
        BigDecimal taxAmount = parseMonetaryTotal(root.get("taxAmount"), "taxAmount", false, issues);
        BigDecimal grandTotal = parseMonetaryTotal(root.get("grandTotal"), "grandTotal", true, issues);

        List<ParsedLineItem> lineItems = parseLineItems(root.get("lineItems"), issues);
        parseUncertainFields(root.get("uncertainFields"), uncertainMetadata, issues);

        return new ParsedExtraction(
                vendorName,
                invoiceNumber,
                invoiceDate,
                dueDate,
                currency,
                subtotal,
                taxAmount,
                grandTotal,
                List.copyOf(lineItems),
                List.copyOf(issues),
                List.copyOf(uncertainMetadata)
        );
    }

    private String extractJsonPayload(String raw) {
        if (!StringUtils.hasText(raw)) {
            return "";
        }
        String trimmed = raw.trim();
        if (trimmed.startsWith("```")) {
            int firstNewline = trimmed.indexOf('\n');
            if (firstNewline > 0) {
                trimmed = trimmed.substring(firstNewline + 1);
            }
            if (trimmed.endsWith("```")) {
                trimmed = trimmed.substring(0, trimmed.length() - 3);
            }
            trimmed = trimmed.trim();
        }
        if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
            return trimmed;
        }
        // Extract the first balanced JSON object when model output includes prose before/after JSON or fences.
        int start = trimmed.indexOf('{');
        if (start < 0) {
            return trimmed;
        }
        int depth = 0;
        boolean inString = false;
        boolean escaped = false;
        for (int i = start; i < trimmed.length(); i++) {
            char ch = trimmed.charAt(i);
            if (escaped) {
                escaped = false;
                continue;
            }
            if (ch == '\\' && inString) {
                escaped = true;
                continue;
            }
            if (ch == '"') {
                inString = !inString;
                continue;
            }
            if (!inString) {
                if (ch == '{') {
                    depth++;
                } else if (ch == '}') {
                    depth--;
                    if (depth == 0) {
                        return trimmed.substring(start, i + 1);
                    }
                }
            }
        }
        return trimmed.substring(start);
    }

    private String readLengthCheckedText(
            JsonNode node,
            String fieldName,
            int maxLength,
            List<ExtractionIssueSpec> issues
    ) {
        if (node == null || node.isNull() || !node.isValueNode()) {
            return null;
        }
        String value = node.asString("").trim();
        if (value.isEmpty() || "null".equalsIgnoreCase(value)) {
            return null;
        }
        if (value.length() > maxLength) {
            issues.add(new ExtractionIssueSpec(
                    fieldName,
                    IssueType.UNCERTAIN_EXTRACTION,
                    IssueSeverity.ERROR,
                    "Extracted " + fieldName + " length (" + value.length() + ") exceeds maximum allowed length (" + maxLength + ").",
                    true
            ));
            return null;
        }
        return value;
    }

    private String readOptionalText(JsonNode node, int maxLength) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (!node.isValueNode()) {
            return null;
        }
        String value = node.asString("").trim();
        if (value.isEmpty() || "null".equalsIgnoreCase(value)) {
            return null;
        }
        return value.length() > maxLength ? value.substring(0, maxLength) : value;
    }

    private LocalDate parseOptionalDate(
            JsonNode node,
            String fieldName,
            boolean required,
            List<ExtractionIssueSpec> issues
    ) {
        String raw = readOptionalText(node, 40);
        if (raw == null) {
            if (required) {
                issues.add(new ExtractionIssueSpec(fieldName, IssueType.MISSING_REQUIRED_FIELD, IssueSeverity.ERROR,
                        fieldName + " could not be extracted from the invoice.", true));
            }
            return null;
        }
        try {
            return LocalDate.parse(raw);
        } catch (DateTimeParseException ex) {
            issues.add(new ExtractionIssueSpec(fieldName, IssueType.UNCERTAIN_EXTRACTION, IssueSeverity.ERROR,
                    "Extracted " + fieldName + " value '" + raw + "' is not a valid ISO-8601 date.", true));
            return null;
        }
    }

    private String parseCurrency(JsonNode node, List<ExtractionIssueSpec> issues) {
        String raw = readOptionalText(node, 16);
        if (raw == null) {
            issues.add(new ExtractionIssueSpec("currency", IssueType.UNKNOWN_CURRENCY, IssueSeverity.ERROR,
                    "Currency could not be extracted from the invoice; preserved as unknown for human review.", true));
            return null;
        }
        String upper = raw.toUpperCase(Locale.ROOT);
        if (!upper.matches("^[A-Z]{3}$")) {
            issues.add(new ExtractionIssueSpec("currency", IssueType.UNKNOWN_CURRENCY, IssueSeverity.ERROR,
                    "Extracted currency '" + raw + "' is not a valid 3-letter ISO-4217 code; preserved as unknown.", true));
            return null;
        }
        try {
            Currency.getInstance(upper);
            return upper;
        } catch (IllegalArgumentException ex) {
            issues.add(new ExtractionIssueSpec("currency", IssueType.UNKNOWN_CURRENCY, IssueSeverity.ERROR,
                    "Extracted currency '" + upper + "' is not a recognized ISO-4217 currency.", true));
            return null;
        }
    }

    private BigDecimal parseMonetaryTotal(
            JsonNode node,
            String fieldName,
            boolean required,
            List<ExtractionIssueSpec> issues
    ) {
        BigDecimal parsed = parseDecimal(node, fieldName, issues);
        if (parsed == null) {
            if (required && issues.stream().noneMatch(i -> fieldName.equals(i.fieldName()))) {
                issues.add(new ExtractionIssueSpec(fieldName, IssueType.MISSING_REQUIRED_FIELD, IssueSeverity.ERROR,
                        fieldName + " could not be extracted from the invoice.", true));
            }
            return null;
        }
        BigDecimal normalized = parsed.stripTrailingZeros();
        if (normalized.scale() > 2) {
            issues.add(new ExtractionIssueSpec(fieldName, IssueType.UNCERTAIN_EXTRACTION, IssueSeverity.ERROR,
                    fieldName + " value '" + parsed.toPlainString() + "' exceeds 2 decimal places; manual verification required.", true));
            return null;
        }
        return normalized.setScale(2, RoundingMode.UNNECESSARY);
    }

    private BigDecimal parseDecimal(JsonNode node, String fieldName, List<ExtractionIssueSpec> issues) {
        if (node == null || node.isNull()) {
            return null;
        }
        String raw = node.isNumber() ? node.decimalValue().toPlainString() : readOptionalText(node, 64);
        if (raw == null) {
            return null;
        }
        try {
            return new BigDecimal(raw);
        } catch (NumberFormatException ex) {
            issues.add(new ExtractionIssueSpec(fieldName, IssueType.UNCERTAIN_EXTRACTION, IssueSeverity.ERROR,
                    "Extracted " + fieldName + " value '" + raw + "' is not a valid decimal number.", true));
            return null;
        }
    }

    private List<ParsedLineItem> parseLineItems(JsonNode lineItemsNode, List<ExtractionIssueSpec> issues) {
        if (lineItemsNode == null || lineItemsNode.isNull()) {
            issues.add(new ExtractionIssueSpec("lineItems", IssueType.MISSING_REQUIRED_FIELD, IssueSeverity.ERROR,
                    "No line items were extracted from the invoice.", true));
            return List.of();
        }
        if (!lineItemsNode.isArray()) {
            issues.add(new ExtractionIssueSpec("lineItems", IssueType.UNCERTAIN_EXTRACTION, IssueSeverity.ERROR,
                    "Extracted lineItems payload was not an array.", true));
            return List.of();
        }
        if (lineItemsNode.isEmpty()) {
            issues.add(new ExtractionIssueSpec("lineItems", IssueType.MISSING_REQUIRED_FIELD, IssueSeverity.ERROR,
                    "No line items were extracted from the invoice.", true));
            return List.of();
        }

        List<ParsedLineItem> items = new ArrayList<>();
        int fallbackLineNumber = 1;
        for (JsonNode itemNode : lineItemsNode) {
            if (!itemNode.isObject()) {
                continue;
            }
            int lineNumber = itemNode.hasNonNull("lineNumber") && itemNode.get("lineNumber").canConvertToInt()
                    && itemNode.get("lineNumber").asInt() > 0
                    ? itemNode.get("lineNumber").asInt()
                    : fallbackLineNumber;
            String description = readOptionalText(itemNode.get("description"), 500);
            BigDecimal quantity = parseScaledDecimal(itemNode.get("quantity"), "lineItems[" + lineNumber + "].quantity", 4, issues);
            BigDecimal unitPrice = parseScaledDecimal(itemNode.get("unitPrice"), "lineItems[" + lineNumber + "].unitPrice", 4, issues);
            BigDecimal lineTotal = parseScaledDecimal(itemNode.get("lineTotal"), "lineItems[" + lineNumber + "].lineTotal", 2, issues);
            Boolean lumpSum = itemNode.hasNonNull("isLumpSum") && itemNode.get("isLumpSum").isBoolean()
                    ? itemNode.get("isLumpSum").asBoolean()
                    : null;

            if (lineTotal == null) {
                issues.add(new ExtractionIssueSpec(
                        "lineItems[" + lineNumber + "].lineTotal",
                        IssueType.MISSING_REQUIRED_FIELD,
                        IssueSeverity.ERROR,
                        "Line " + lineNumber + " is missing lineTotal.",
                        true
                ));
            }
            if ((quantity == null) != (unitPrice == null)) {
                String missingField = quantity == null ? "quantity" : "unitPrice";
                issues.add(new ExtractionIssueSpec(
                        "lineItems[" + lineNumber + "]." + missingField,
                        IssueType.MISSING_REQUIRED_FIELD,
                        IssueSeverity.ERROR,
                        "Line " + lineNumber + " is missing " + missingField + " while the other unit component is present.",
                        true
                ));
            } else if (quantity == null && Boolean.FALSE.equals(lumpSum)) {
                issues.add(new ExtractionIssueSpec(
                        "lineItems[" + lineNumber + "]",
                        IssueType.UNCERTAIN_EXTRACTION,
                        IssueSeverity.ERROR,
                        "Line " + lineNumber + " is missing quantity and unitPrice and was not confirmed as a lump-sum item.",
                        true
                ));
            }

            items.add(new ParsedLineItem(lineNumber, description, quantity, unitPrice, lineTotal));
            fallbackLineNumber++;
        }
        if (items.isEmpty()) {
            issues.add(new ExtractionIssueSpec("lineItems", IssueType.MISSING_REQUIRED_FIELD, IssueSeverity.ERROR,
                    "No valid line items were extracted from the invoice.", true));
        }
        return items;
    }

    private BigDecimal parseScaledDecimal(
            JsonNode node,
            String fieldName,
            int maxScale,
            List<ExtractionIssueSpec> issues
    ) {
        BigDecimal parsed = parseDecimal(node, fieldName, issues);
        if (parsed == null) {
            return null;
        }
        BigDecimal normalized = parsed.stripTrailingZeros();
        if (normalized.scale() > maxScale) {
            issues.add(new ExtractionIssueSpec(fieldName, IssueType.UNCERTAIN_EXTRACTION, IssueSeverity.ERROR,
                    fieldName + " value '" + parsed.toPlainString() + "' exceeds " + maxScale + " decimal places.", true));
            return null;
        }
        return normalized.setScale(maxScale, RoundingMode.UNNECESSARY);
    }

    private void parseUncertainFields(
            JsonNode uncertainNode,
            List<UncertainFieldMetadata> uncertainMetadata,
            List<ExtractionIssueSpec> issues
    ) {
        if (uncertainNode == null || !uncertainNode.isArray()) {
            return;
        }
        for (JsonNode entry : uncertainNode) {
            if (!entry.isObject()) {
                continue;
            }
            String fieldName = readOptionalText(entry.get("fieldName"), 100);
            String reason = readOptionalText(entry.get("reason"), 400);
            BigDecimal confidence = null;
            if (entry.hasNonNull("confidence") && entry.get("confidence").isNumber()) {
                confidence = entry.get("confidence").decimalValue();
            }
            if (fieldName != null) {
                uncertainMetadata.add(new UncertainFieldMetadata(fieldName, confidence, reason));
                boolean lowConfidence = confidence == null
                        || confidence.compareTo(extractionProperties.minConfidenceThreshold()) < 0
                        || reason != null;
                if (lowConfidence) {
                    String confidenceLabel = confidence != null ? " (AI confidence: " + confidence.toPlainString() + ")" : "";
                    String message = "Uncertain extraction for '" + fieldName + "'" + confidenceLabel
                            + (reason != null ? ": " + reason : ".");
                    issues.add(new ExtractionIssueSpec(fieldName, IssueType.UNCERTAIN_EXTRACTION, IssueSeverity.WARNING, message, true));
                }
            }
        }
    }

    public record ParsedLineItem(
            int lineNumber,
            String description,
            BigDecimal quantity,
            BigDecimal unitPrice,
            BigDecimal lineTotal
    ) {
    }

    public record ExtractionIssueSpec(
            String fieldName,
            IssueType issueType,
            IssueSeverity severity,
            String message,
            boolean blocksApproval
    ) {
    }

    public record ParsedExtraction(
            String vendorName,
            String invoiceNumber,
            LocalDate invoiceDate,
            LocalDate dueDate,
            String currency,
            BigDecimal subtotal,
            BigDecimal taxAmount,
            BigDecimal grandTotal,
            List<ParsedLineItem> lineItems,
            List<ExtractionIssueSpec> issues,
            List<UncertainFieldMetadata> uncertainFields
    ) {
        public ParsedExtraction withAdditionalIssues(List<ExtractionIssueSpec> extraIssues) {
            if (extraIssues == null || extraIssues.isEmpty()) {
                return this;
            }
            List<ExtractionIssueSpec> combined = new ArrayList<>(this.issues);
            combined.addAll(extraIssues);
            return new ParsedExtraction(
                    vendorName,
                    invoiceNumber,
                    invoiceDate,
                    dueDate,
                    currency,
                    subtotal,
                    taxAmount,
                    grandTotal,
                    lineItems,
                    List.copyOf(combined),
                    uncertainFields
            );
        }
    }
}
