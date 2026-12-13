package com.invoiceguard.service.extraction;

public interface InvoiceExtractionClient {

    RawExtractionResponse extract(PdfTextExtractionService.DocumentExtractionInput input);

    record RawExtractionResponse(
            String rawJson,
            String extractionMode
    ) {
    }
}
