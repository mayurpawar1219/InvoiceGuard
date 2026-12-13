package com.invoiceguard.service.extraction;

import com.invoiceguard.dto.response.InvoiceExtractionResponse;
import com.invoiceguard.enums.IssueSeverity;
import com.invoiceguard.enums.IssueType;
import com.invoiceguard.exception.AiExtractionException;
import com.invoiceguard.exception.AiExtractionException.FailureCategory;
import com.invoiceguard.exception.InvalidFileException;
import com.invoiceguard.service.duplicate.InvoiceNormalizationService;
import com.invoiceguard.service.invoice.DocumentStorageService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * Non-transactional orchestrator for AI extraction.
 * External PDF processing and Gemini network calls occur outside database transactions.
 */
@Service
public class InvoiceExtractionService {

    private static final Logger log = LoggerFactory.getLogger(InvoiceExtractionService.class);

    private final InvoiceExtractionPersistenceService persistenceService;
    private final DocumentStorageService documentStorageService;
    private final PdfTextExtractionService pdfTextExtractionService;
    private final InvoiceExtractionClient extractionClient;
    private final ExtractionResponseParser responseParser;
    private final InvoiceNormalizationService normalizationService;

    public InvoiceExtractionService(
            InvoiceExtractionPersistenceService persistenceService,
            DocumentStorageService documentStorageService,
            PdfTextExtractionService pdfTextExtractionService,
            InvoiceExtractionClient extractionClient,
            ExtractionResponseParser responseParser,
            InvoiceNormalizationService normalizationService
    ) {
        this.persistenceService = persistenceService;
        this.documentStorageService = documentStorageService;
        this.pdfTextExtractionService = pdfTextExtractionService;
        this.extractionClient = extractionClient;
        this.responseParser = responseParser;
        this.normalizationService = normalizationService;
    }

    public InvoiceExtractionResponse extract(Long invoiceId) {
        InvoiceExtractionPersistenceService.InvoiceDocumentRef ref = persistenceService.loadActiveDocumentRef(invoiceId);
        byte[] documentBytes = documentStorageService.readBytes(ref.storedFilePath());

        PdfTextExtractionService.DocumentExtractionInput input;
        try {
            input = pdfTextExtractionService.prepareInput(documentBytes, ref.contentType());
        } catch (InvalidFileException ex) {
            persistenceService.recordExtractionFailure(invoiceId, ex.getErrorCode(), ex.getMessage());
            throw ex;
        }

        InvoiceExtractionClient.RawExtractionResponse rawResponse;
        try {
            rawResponse = extractionClient.extract(input);
        } catch (AiExtractionException ex) {
            if (ex.getCategory() != FailureCategory.CAPACITY_EXHAUSTED) {
                persistenceService.recordExtractionFailure(invoiceId, ex.getCategory().getErrorCode(), ex.getMessage());
            }
            throw ex;
        } catch (RuntimeException ex) {
            persistenceService.recordExtractionFailure(invoiceId, FailureCategory.PROVIDER_ERROR.getErrorCode(), "Unexpected AI extraction error");
            throw new AiExtractionException(FailureCategory.PROVIDER_ERROR, "Unexpected AI extraction failure.", ex);
        }

        ExtractionResponseParser.ParsedExtraction parsed;
        try {
            parsed = responseParser.parseAndValidate(rawResponse.rawJson());
        } catch (AiExtractionException ex) {
            persistenceService.recordExtractionFailure(invoiceId, ex.getCategory().getErrorCode(), ex.getMessage());
            throw ex;
        }

        List<ExtractionResponseParser.ExtractionIssueSpec> additionalIssues = new ArrayList<>();
        InvoiceNormalizationService.NormalizationResult vendorNorm =
                normalizationService.normalizeVendorNameChecked(parsed.vendorName());
        if (vendorNorm.exceedsMaxLength()) {
            additionalIssues.add(new ExtractionResponseParser.ExtractionIssueSpec(
                    "normalizedVendorName",
                    IssueType.UNCERTAIN_EXTRACTION,
                    IssueSeverity.ERROR,
                    "Normalized vendor name length (" + vendorNorm.actualLength()
                            + ") exceeds column limit (" + vendorNorm.maxLength() + ") after NFKC normalization.",
                    true
            ));
        }

        InvoiceNormalizationService.NormalizationResult numberNorm =
                normalizationService.normalizeInvoiceNumberChecked(parsed.invoiceNumber());
        if (numberNorm.exceedsMaxLength()) {
            additionalIssues.add(new ExtractionResponseParser.ExtractionIssueSpec(
                    "normalizedInvoiceNumber",
                    IssueType.UNCERTAIN_EXTRACTION,
                    IssueSeverity.ERROR,
                    "Normalized invoice number length (" + numberNorm.actualLength()
                            + ") exceeds column limit (" + numberNorm.maxLength() + ") after NFKC normalization.",
                    true
            ));
        }

        ExtractionResponseParser.ParsedExtraction finalParsed = additionalIssues.isEmpty()
                ? parsed
                : parsed.withAdditionalIssues(additionalIssues);

        InvoiceExtractionResponse response = persistenceService.applyExtractionResult(
                invoiceId,
                ref.version(),
                finalParsed,
                vendorNorm.normalizedValue(),
                numberNorm.normalizedValue(),
                rawResponse.extractionMode()
        );
        log.info("Extracted invoice id={}, mode={}, status={}, items={}, issues={}",
                invoiceId, rawResponse.extractionMode(), response.verificationStatus(),
                response.extractedItemCount(), response.createdIssueCount());
        return response;
    }
}
