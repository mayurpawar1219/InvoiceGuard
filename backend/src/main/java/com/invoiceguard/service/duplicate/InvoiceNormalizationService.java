package com.invoiceguard.service.duplicate;

import org.springframework.stereotype.Service;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Deterministic, conservative normalization for duplicate candidate lookups.
 * Preserves meaningful internal punctuation and revision suffixes while removing
 * whitespace noise and outer boundary punctuation, and validates column limits
 * after NFKC normalization without silent truncation.
 */
@Service
public class InvoiceNormalizationService {

    public static final int MAX_VENDOR_LENGTH = 255;
    public static final int MAX_INVOICE_NUMBER_LENGTH = 100;

    private static final Pattern WHITESPACE_RUNS = Pattern.compile("\\s+");
    private static final Pattern VENDOR_OUTER_PUNCTUATION = Pattern.compile("^[\\s.,;:'\"]+|[\\s.,;:'\"]+$");
    private static final Pattern INVOICE_NO_OUTER_PUNCTUATION = Pattern.compile("^[\\s#:;.'\"]+|[\\s:;.'\"]+$");

    public String normalizeVendorName(String rawVendorName) {
        NormalizationResult result = normalizeVendorNameChecked(rawVendorName);
        return result.exceedsMaxLength() ? null : result.normalizedValue();
    }

    public String normalizeInvoiceNumber(String rawInvoiceNumber) {
        NormalizationResult result = normalizeInvoiceNumberChecked(rawInvoiceNumber);
        return result.exceedsMaxLength() ? null : result.normalizedValue();
    }

    public NormalizationResult normalizeVendorNameChecked(String rawVendorName) {
        String normalized = normalizeCore(rawVendorName, VENDOR_OUTER_PUNCTUATION);
        if (normalized == null) {
            return new NormalizationResult(null, false, 0, MAX_VENDOR_LENGTH);
        }
        boolean tooLong = normalized.length() > MAX_VENDOR_LENGTH;
        return new NormalizationResult(tooLong ? null : normalized, tooLong, normalized.length(), MAX_VENDOR_LENGTH);
    }

    public NormalizationResult normalizeInvoiceNumberChecked(String rawInvoiceNumber) {
        String normalized = normalizeCore(rawInvoiceNumber, INVOICE_NO_OUTER_PUNCTUATION);
        if (normalized == null) {
            return new NormalizationResult(null, false, 0, MAX_INVOICE_NUMBER_LENGTH);
        }
        boolean tooLong = normalized.length() > MAX_INVOICE_NUMBER_LENGTH;
        return new NormalizationResult(tooLong ? null : normalized, tooLong, normalized.length(), MAX_INVOICE_NUMBER_LENGTH);
    }

    private String normalizeCore(String raw, Pattern outerPunctuationPattern) {
        if (raw == null) {
            return null;
        }
        String nfkc = Normalizer.normalize(raw, Normalizer.Form.NFKC);
        String collapsed = WHITESPACE_RUNS.matcher(nfkc.trim()).replaceAll(" ");
        String upper = collapsed.toUpperCase(Locale.ROOT);
        String stripped = outerPunctuationPattern.matcher(upper).replaceAll("");
        String result = WHITESPACE_RUNS.matcher(stripped.trim()).replaceAll(" ");
        return result.isEmpty() ? null : result;
    }

    public record NormalizationResult(
            String normalizedValue,
            boolean exceedsMaxLength,
            int actualLength,
            int maxLength
    ) {
    }
}
