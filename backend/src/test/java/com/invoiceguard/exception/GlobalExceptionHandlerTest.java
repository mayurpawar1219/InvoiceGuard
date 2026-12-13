package com.invoiceguard.exception;

import com.invoiceguard.exception.AiExtractionException.FailureCategory;
import org.junit.jupiter.api.Test;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

import static org.assertj.core.api.Assertions.assertThat;

class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    void mapsMaxUploadSizeTo413WithoutInternalLeakage() {
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/invoices");
        ResponseEntity<ApiErrorResponse> response = handler.handleMaxUploadSize(new MaxUploadSizeExceededException(10485760L), req);

        assertThat(response.getStatusCode().value()).isEqualTo(413);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().errorCode()).isEqualTo("FILE_TOO_LARGE");
        assertThat(response.getBody().path()).isEqualTo("/api/invoices");
    }

    @Test
    void masksInternalStorageAndUnexpectedErrors() {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/invoices/1/file");
        ResponseEntity<ApiErrorResponse> storageErr = handler.handleStorage(new StorageException("E:/secret/path/disk full"), req);
        ResponseEntity<ApiErrorResponse> unknownErr = handler.handleUnexpected(new RuntimeException("JDBC password=secret"), req);

        assertThat(storageErr.getStatusCode().value()).isEqualTo(500);
        assertThat(storageErr.getBody().message()).doesNotContain("E:/secret");
        assertThat(unknownErr.getStatusCode().value()).isEqualTo(500);
        assertThat(unknownErr.getBody().message()).doesNotContain("password");
    }

    @Test
    void mapsAiFailureCategoriesToAppropriateHttpCodes() {
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/invoices/1/extract");

        assertThat(handler.handleAiExtraction(new AiExtractionException(FailureCategory.TIMEOUT, "timeout"), req)
                .getStatusCode().value()).isEqualTo(504);
        assertThat(handler.handleAiExtraction(new AiExtractionException(FailureCategory.RATE_LIMITED, "429"), req)
                .getStatusCode().value()).isEqualTo(429);
        assertThat(handler.handleAiExtraction(new AiExtractionException(FailureCategory.CAPACITY_EXHAUSTED, "busy"), req)
                .getStatusCode().value()).isEqualTo(503);
        assertThat(handler.handleAiExtraction(new AiExtractionException(FailureCategory.NOT_CONFIGURED, "missing key"), req)
                .getStatusCode().value()).isEqualTo(503);
        assertThat(handler.handleAiExtraction(new AiExtractionException(FailureCategory.INVALID_RESPONSE, "bad json"), req)
                .getStatusCode().value()).isEqualTo(502);
        assertThat(handler.handleOptimisticLock(new OptimisticLockingFailureException("stale version"), req)
                .getStatusCode().value()).isEqualTo(409);
    }
}
