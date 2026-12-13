package com.invoiceguard;

import com.invoiceguard.entity.Invoice;
import com.invoiceguard.entity.VerificationIssue;
import com.invoiceguard.enums.AuditAction;
import com.invoiceguard.enums.IssueType;
import com.invoiceguard.enums.ReviewStatus;
import com.invoiceguard.enums.VerificationStatus;
import com.invoiceguard.exception.AiExtractionException;
import com.invoiceguard.exception.AiExtractionException.FailureCategory;
import com.invoiceguard.repository.AuditLogRepository;
import com.invoiceguard.repository.InvoiceItemRepository;
import com.invoiceguard.repository.InvoiceRepository;
import com.invoiceguard.repository.VerificationIssueRepository;
import com.invoiceguard.service.extraction.InvoiceExtractionClient;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("mysql-test")
@EnabledIfEnvironmentVariable(named = "MYSQL_TEST_USERNAME", matches = ".+")
@EnabledIfEnvironmentVariable(named = "MYSQL_TEST_PASSWORD", matches = ".+")
class InvoiceEndToEndMySqlIntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private InvoiceRepository invoiceRepository;

    @Autowired
    private InvoiceItemRepository invoiceItemRepository;

    @Autowired
    private VerificationIssueRepository verificationIssueRepository;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @MockitoBean
    private InvoiceExtractionClient extractionClient;

    @Test
    void uploadRetrieveDownloadDuplicateConflictAndArchiveLifecycle() throws Exception {
        byte[] pdfBytes = createSamplePdf("Council Upload Lifecycle " + UUID.randomUUID());
        MockMultipartFile pdfFile = new MockMultipartFile("file", "council-invoice.pdf", "application/pdf", pdfBytes);

        MvcResult uploadResult = mockMvc.perform(multipart("/api/invoices").file(pdfFile))
                .andExpect(status().isCreated())
                .andExpect(header().exists("Location"))
                .andExpect(jsonPath("$.verificationStatus").value("PENDING_EXTRACTION"))
                .andExpect(jsonPath("$.reviewStatus").value("PENDING_REVIEW"))
                .andReturn();

        Long invoiceId = JSON.readTree(uploadResult.getResponse().getContentAsString()).get("id").asLong();

        // Exact SHA-256 duplicate under different filename -> 409 Conflict
        MockMultipartFile renamedDuplicate = new MockMultipartFile("file", "renamed-copy.pdf", "application/pdf", pdfBytes);
        mockMvc.perform(multipart("/api/invoices").file(renamedDuplicate))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("DUPLICATE_DOCUMENT_CONTENT"));

        // Detail retrieval does not expose storedFilePath
        mockMvc.perform(get("/api/invoices/{id}", invoiceId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(invoiceId))
                .andExpect(jsonPath("$.storedFilePath").doesNotExist())
                .andExpect(jsonPath("$.vendorName").isEmpty());

        // Paginated listing + invalid sort rejection (M7)
        mockMvc.perform(get("/api/invoices").param("page", "0").param("size", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isArray())
                .andExpect(jsonPath("$.page").value(0));

        mockMvc.perform(get("/api/invoices").param("sortBy", "invalidColumn"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("INVALID_REQUEST"));

        mockMvc.perform(get("/api/invoices").param("query", "x".repeat(121)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("INVALID_REQUEST"));

        // Secure file retrieval with defensive security headers
        byte[] downloaded = mockMvc.perform(get("/api/invoices/{id}/file", invoiceId))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("X-Frame-Options", "SAMEORIGIN"))
                .andExpect(header().string("Content-Security-Policy", "default-src 'none'; sandbox"))
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
                .andExpect(header().string("Content-Type", MediaType.APPLICATION_PDF_VALUE))
                .andReturn()
                .getResponse()
                .getContentAsByteArray();
        assertThat(downloaded).isEqualTo(pdfBytes);

        // Archive releases SHA-256 lock and records ARCHIVED audit log
        mockMvc.perform(patch("/api/invoices/{id}/archive", invoiceId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.archived").value(true));

        assertThat(auditLogRepository.findByInvoiceIdOrderByOccurredAtAsc(invoiceId))
                .extracting(log -> log.getAction())
                .containsExactly(AuditAction.UPLOADED, AuditAction.ARCHIVED);

        mockMvc.perform(patch("/api/invoices/{id}/archive", invoiceId))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("INVOICE_ALREADY_ARCHIVED"));

        mockMvc.perform(multipart("/api/invoices").file(renamedDuplicate))
                .andExpect(status().isCreated());
    }

    @Test
    void uploadValidationRejectsBadSignatureEmptyAndCorruptedPdfOnExtract() throws Exception {
        byte[] jpgHeader = new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0};
        byte[] jpgSuffix = UUID.randomUUID().toString().getBytes(StandardCharsets.UTF_8);
        byte[] jpg = new byte[jpgHeader.length + jpgSuffix.length];
        System.arraycopy(jpgHeader, 0, jpg, 0, jpgHeader.length);
        System.arraycopy(jpgSuffix, 0, jpg, jpgHeader.length, jpgSuffix.length);
        mockMvc.perform(multipart("/api/invoices")
                        .file(new MockMultipartFile("file", "scan.jpg", "image/jpeg", jpg)))
                .andExpect(status().isCreated());

        byte[] pngHeader = new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};
        byte[] pngSuffix = UUID.randomUUID().toString().getBytes(StandardCharsets.UTF_8);
        byte[] png = new byte[pngHeader.length + pngSuffix.length];
        System.arraycopy(pngHeader, 0, png, 0, pngHeader.length);
        System.arraycopy(pngSuffix, 0, png, pngHeader.length, pngSuffix.length);
        mockMvc.perform(multipart("/api/invoices")
                        .file(new MockMultipartFile("file", "scan.png", "image/png", png)))
                .andExpect(status().isCreated());

        mockMvc.perform(multipart("/api/invoices")
                        .file(new MockMultipartFile("file", "empty.pdf", "application/pdf", new byte[0])))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("EMPTY_FILE"));

        mockMvc.perform(multipart("/api/invoices")
                        .file(new MockMultipartFile("file", "spoof.pdf", "application/pdf", "plain text".getBytes(StandardCharsets.UTF_8))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("INVALID_FILE_SIGNATURE"));

        // M1: Corrupted PDF passes header check on upload, then fails safely on /extract while preserving file
        byte[] corruptedPdf = ("%PDF-1.7\ncorrupted-" + UUID.randomUUID()).getBytes(StandardCharsets.UTF_8);
        MvcResult uploadCorrupted = mockMvc.perform(multipart("/api/invoices")
                        .file(new MockMultipartFile("file", "corrupt.pdf", "application/pdf", corruptedPdf)))
                .andExpect(status().isCreated())
                .andReturn();
        Long corruptId = JSON.readTree(uploadCorrupted.getResponse().getContentAsString()).get("id").asLong();

        mockMvc.perform(post("/api/invoices/{id}/extract", corruptId))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("CORRUPTED_PDF"));

        Invoice corruptInvoice = invoiceRepository.findById(corruptId).orElseThrow();
        assertThat(corruptInvoice.getVerificationStatus()).isEqualTo(VerificationStatus.EXTRACTION_FAILED);
        mockMvc.perform(get("/api/invoices/{id}/file", corruptId)).andExpect(status().isOk());

        mockMvc.perform(get("/api/invoices/{id}", 9999999L))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("RESOURCE_NOT_FOUND"));
    }

    @Test
    void extractVerifyDuplicatesRejectedAndResolvedDuplicateLifecycle() throws Exception {
        String uniqueSuffix = UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        String invoiceNo = "INV-2026-" + uniqueSuffix;

        Long invoice1 = uploadSamplePdf("Original " + uniqueSuffix);

        String validAiJson = """
                {
                  "vendorName": "Civic Works & Co.",
                  "invoiceNumber": "%s",
                  "invoiceDate": "2026-12-01",
                  "dueDate": "2026-12-30",
                  "currency": "GBP",
                  "subtotal": "100.00",
                  "taxAmount": "20.00",
                  "grandTotal": "120.00",
                  "lineItems": [
                    {"lineNumber": 1, "description": "Road Maintenance", "quantity": "2.0000", "unitPrice": "50.0000", "lineTotal": "100.00"}
                  ],
                  "uncertainFields": []
                }
                """.formatted(invoiceNo);

        when(extractionClient.extract(any()))
                .thenReturn(new InvoiceExtractionClient.RawExtractionResponse(validAiJson, "PDF_TEXT"));

        mockMvc.perform(post("/api/invoices/{id}/extract", invoice1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.verificationStatus").value("EXTRACTED"))
                .andExpect(jsonPath("$.extractedItemCount").value(1));

        // Repeat extraction -> zero duplicate line items
        mockMvc.perform(post("/api/invoices/{id}/extract", invoice1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.extractedItemCount").value(1));
        assertThat(invoiceItemRepository.findByInvoiceIdOrderByLineNumberAsc(invoice1)).hasSize(1);

        // Before verification -> not ready for approval
        mockMvc.perform(get("/api/invoices/{id}/approval-readiness", invoice1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.readyForApproval").value(false));

        mockMvc.perform(post("/api/invoices/{id}/verify", invoice1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.verificationStatus").value("VALID"))
                .andExpect(jsonPath("$.readyForApproval").value(true));

        // Second file matching normalized vendor & invoice # -> saved & flagged POTENTIAL_DUPLICATE
        Long invoice2 = uploadSamplePdf("Rescan Copy " + uniqueSuffix);
        String duplicateScanJson = """
                {
                  "vendorName": "  civic works & co  ",
                  "invoiceNumber": " #%s ",
                  "invoiceDate": "2026-12-01",
                  "dueDate": "2026-12-30",
                  "currency": "GBP",
                  "subtotal": "100.00",
                  "taxAmount": "20.00",
                  "grandTotal": "120.00",
                  "lineItems": [
                    {"lineNumber": 1, "description": "Road Maintenance", "quantity": "2.0000", "unitPrice": "50.0000", "lineTotal": "100.00"}
                  ],
                  "uncertainFields": []
                }
                """.formatted(invoiceNo.toLowerCase());

        when(extractionClient.extract(any()))
                .thenReturn(new InvoiceExtractionClient.RawExtractionResponse(duplicateScanJson, "PDF_TEXT"));

        mockMvc.perform(post("/api/invoices/{id}/extract", invoice2)).andExpect(status().isOk());
        mockMvc.perform(post("/api/invoices/{id}/verify", invoice2))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.verificationStatus").value("POTENTIAL_DUPLICATE"))
                .andExpect(jsonPath("$.readyForApproval").value(false))
                .andExpect(jsonPath("$.potentialDuplicates[0].invoiceId").value(invoice1));

        // H1: Resolve duplicate issue on invoice2 -> re-verifying does NOT recreate issue for invoice1
        VerificationIssue dupIssue = verificationIssueRepository.findByInvoiceIdOrderByCreatedAtAsc(invoice2).stream()
                .filter(i -> i.getIssueType() == IssueType.POTENTIAL_DUPLICATE)
                .findFirst().orElseThrow();
        dupIssue.resolve(Instant.now());
        verificationIssueRepository.saveAndFlush(dupIssue);

        mockMvc.perform(post("/api/invoices/{id}/verify", invoice2))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.verificationStatus").value("VALID"))
                .andExpect(jsonPath("$.readyForApproval").value(true));

        // H1: Genuinely NEW duplicate candidate invoice3 appears -> new POTENTIAL_DUPLICATE issue created!
        Long invoice3 = uploadSamplePdf("Third Copy " + uniqueSuffix);
        mockMvc.perform(post("/api/invoices/{id}/extract", invoice3)).andExpect(status().isOk());

        mockMvc.perform(post("/api/invoices/{id}/verify", invoice2))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.verificationStatus").value("POTENTIAL_DUPLICATE"))
                .andExpect(jsonPath("$.readyForApproval").value(false))
                .andExpect(jsonPath("$.potentialDuplicates[0].invoiceId").value(invoice3));

        // H1: Rejected review status is preserved across /verify and /approval-readiness always returns false
        Invoice inv2Entity = invoiceRepository.findById(invoice2).orElseThrow();
        inv2Entity.updateStatuses(VerificationStatus.VALID, ReviewStatus.REJECTED);
        invoiceRepository.saveAndFlush(inv2Entity);

        mockMvc.perform(post("/api/invoices/{id}/verify", invoice3))
                .andExpect(status().isOk());
        // Archive invoice1 and invoice3 so invoice2 passes checks, yet remains REJECTED
        mockMvc.perform(patch("/api/invoices/{id}/archive", invoice1)).andExpect(status().isOk());
        mockMvc.perform(patch("/api/invoices/{id}/archive", invoice3)).andExpect(status().isOk());

        mockMvc.perform(post("/api/invoices/{id}/verify", invoice2))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.verificationStatus").value("VALID"))
                .andExpect(jsonPath("$.reviewStatus").value("REJECTED"))
                .andExpect(jsonPath("$.readyForApproval").value(false));

        mockMvc.perform(get("/api/invoices/{id}/approval-readiness", invoice2))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reviewStatus").value("REJECTED"))
                .andExpect(jsonPath("$.readyForApproval").value(false));
    }

    @Test
    void reExtractionSupersedesStaleVerificationIssuesAndPreservesHistory() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        Long invoiceId = uploadSamplePdf("ReExtract " + suffix);

        // 1. Extract with bad arithmetic (100 != 2 * 40), then verify -> VALIDATION_FAILED
        String badMathJson = """
                {
                  "vendorName": "Northwind Services",
                  "invoiceNumber": "NW-%s",
                  "invoiceDate": "2026-12-01",
                  "dueDate": "2026-12-30",
                  "currency": "GBP",
                  "subtotal": "100.00",
                  "taxAmount": "20.00",
                  "grandTotal": "120.00",
                  "lineItems": [
                    {"lineNumber": 1, "description": "Audit", "quantity": "2.0000", "unitPrice": "40.0000", "lineTotal": "100.00"}
                  ],
                  "uncertainFields": []
                }
                """.formatted(suffix);

        when(extractionClient.extract(any()))
                .thenReturn(new InvoiceExtractionClient.RawExtractionResponse(badMathJson, "PDF_TEXT"));
        mockMvc.perform(post("/api/invoices/{id}/extract", invoiceId)).andExpect(status().isOk());
        mockMvc.perform(post("/api/invoices/{id}/verify", invoiceId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.verificationStatus").value("VALIDATION_FAILED"));

        // Create a historical human-resolved issue to confirm resolvedAt is untouched on re-extract
        Invoice entity = invoiceRepository.findById(invoiceId).orElseThrow();
        Instant historicalResolvedAt = Instant.parse("2026-12-05T09:00:00Z");
        VerificationIssue historicalIssue = VerificationIssue.create(
                entity, "dueDate", IssueType.MISSING_REQUIRED_FIELD, com.invoiceguard.enums.IssueSeverity.WARNING,
                "Confirmed due date manually", false
        );
        historicalIssue.resolve(historicalResolvedAt);
        verificationIssueRepository.saveAndFlush(historicalIssue);

        // 2. Re-extract with corrected unitPrice (50.0000) -> old arithmetic mismatch superseded (not deleted!), status EXTRACTED (not VALID!)
        String correctedJson = """
                {
                  "vendorName": "Northwind Services",
                  "invoiceNumber": "NW-%s",
                  "invoiceDate": "2026-12-01",
                  "dueDate": "2026-12-30",
                  "currency": "GBP",
                  "subtotal": "100.00",
                  "taxAmount": "20.00",
                  "grandTotal": "120.00",
                  "lineItems": [
                    {"lineNumber": 1, "description": "Audit", "quantity": "2.0000", "unitPrice": "50.0000", "lineTotal": "100.00"}
                  ],
                  "uncertainFields": []
                }
                """.formatted(suffix);

        when(extractionClient.extract(any()))
                .thenReturn(new InvoiceExtractionClient.RawExtractionResponse(correctedJson, "PDF_TEXT"));
        mockMvc.perform(post("/api/invoices/{id}/extract", invoiceId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.verificationStatus").value("EXTRACTED"))
                .andExpect(jsonPath("$.createdIssueCount").value(0));

        // Must NOT be ready for approval until /verify runs again
        mockMvc.perform(get("/api/invoices/{id}/approval-readiness", invoiceId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.readyForApproval").value(false));

        List<VerificationIssue> issuesAfterReExtract = verificationIssueRepository.findByInvoiceIdOrderByCreatedAtAsc(invoiceId);
        assertThat(issuesAfterReExtract).hasSize(2);
        assertThat(issuesAfterReExtract).allMatch(VerificationIssue::isResolved);
        assertThat(issuesAfterReExtract).anyMatch(i -> i.getMessage().contains("[Superseded: Re-extraction executed]"));
        assertThat(issuesAfterReExtract).anyMatch(i -> historicalResolvedAt.equals(i.getResolvedAt()));

        // Verify corrected extraction -> VALID & readyForApproval=true
        mockMvc.perform(post("/api/invoices/{id}/verify", invoiceId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.verificationStatus").value("VALID"))
                .andExpect(jsonPath("$.readyForApproval").value(true));

        // 3. Re-extract with missing fields -> repeated call does not duplicate open issues
        String missingFieldsJson = """
                {
                  "vendorName": null,
                  "invoiceNumber": "NW-%s",
                  "invoiceDate": "2026-12-01",
                  "currency": "GBP",
                  "subtotal": "100.00",
                  "taxAmount": null,
                  "grandTotal": "100.00",
                  "lineItems": [
                    {"lineNumber": 1, "description": "Retainer", "quantity": null, "unitPrice": null, "lineTotal": "100.00"}
                  ],
                  "uncertainFields": []
                }
                """.formatted(suffix);

        when(extractionClient.extract(any()))
                .thenReturn(new InvoiceExtractionClient.RawExtractionResponse(missingFieldsJson, "PDF_TEXT"));
        mockMvc.perform(post("/api/invoices/{id}/extract", invoiceId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.verificationStatus").value("MISSING_INFORMATION"))
                .andExpect(jsonPath("$.createdIssueCount").value(1));

        mockMvc.perform(post("/api/invoices/{id}/extract", invoiceId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.createdIssueCount").value(1));

        // Verify lump-sum + missing tax -> NOT_VERIFIABLE line arithmetic, blocking missing tax
        mockMvc.perform(post("/api/invoices/{id}/verify", invoiceId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.verificationStatus").value("MISSING_INFORMATION"))
                .andExpect(jsonPath("$.readyForApproval").value(false))
                .andExpect(jsonPath("$.notVerifiableChecks[0].status").value("NOT_VERIFIABLE"));

        // Verify /items and /issues endpoints directly
        mockMvc.perform(get("/api/invoices/{id}/items", invoiceId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].lineNumber").value(1));
        mockMvc.perform(get("/api/invoices/{id}/issues", invoiceId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray());
    }

    @Test
    void geminiFailuresPreserveInvoiceAndRecordExtractionFailed() throws Exception {
        Long invoiceId = uploadSamplePdf("Timeout Test " + UUID.randomUUID());

        when(extractionClient.extract(any()))
                .thenThrow(new AiExtractionException(FailureCategory.TIMEOUT, "Gemini timed out"));

        mockMvc.perform(post("/api/invoices/{id}/extract", invoiceId))
                .andExpect(status().isGatewayTimeout())
                .andExpect(jsonPath("$.errorCode").value("AI_EXTRACTION_TIMEOUT"));

        var updated = invoiceRepository.findById(invoiceId).orElseThrow();
        assertThat(updated.getVerificationStatus()).isEqualTo(VerificationStatus.EXTRACTION_FAILED);
        assertThat(updated.getReviewStatus()).isEqualTo(ReviewStatus.REQUIRES_ATTENTION);
        assertThat(auditLogRepository.findByInvoiceIdOrderByOccurredAtAsc(invoiceId))
                .extracting(log -> log.getAction())
                .contains(AuditAction.UPLOADED, AuditAction.EXTRACTION_FAILED);
    }

    @Test
    void approvedInvoiceBlocksReExtractionAndReVerificationAndPreservesData() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        Long invoiceId = uploadSamplePdf("Approved " + suffix);

        String validJson = """
                {
                  "vendorName": "Approved Supplies Ltd",
                  "invoiceNumber": "APP-%s",
                  "invoiceDate": "2026-12-01",
                  "dueDate": "2026-12-30",
                  "currency": "GBP",
                  "subtotal": "200.00",
                  "taxAmount": "40.00",
                  "grandTotal": "240.00",
                  "lineItems": [
                    {"lineNumber": 1, "description": "Drainage Works", "quantity": "4.0000", "unitPrice": "50.0000", "lineTotal": "200.00"}
                  ],
                  "uncertainFields": []
                }
                """.formatted(suffix);
        when(extractionClient.extract(any()))
                .thenReturn(new InvoiceExtractionClient.RawExtractionResponse(validJson, "PDF_TEXT"));

        mockMvc.perform(post("/api/invoices/{id}/extract", invoiceId)).andExpect(status().isOk());
        mockMvc.perform(post("/api/invoices/{id}/verify", invoiceId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.verificationStatus").value("VALID"));

        Invoice approved = invoiceRepository.findById(invoiceId).orElseThrow();
        approved.updateStatuses(VerificationStatus.VALID, ReviewStatus.APPROVED);
        invoiceRepository.saveAndFlush(approved);

        // Readiness must return false for already-approved invoice
        mockMvc.perform(get("/api/invoices/{id}/approval-readiness", invoiceId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reviewStatus").value("APPROVED"))
                .andExpect(jsonPath("$.readyForApproval").value(false));

        // Re-extraction and re-verification are rejected with 409 Conflict
        mockMvc.perform(post("/api/invoices/{id}/extract", invoiceId))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("INVOICE_ALREADY_APPROVED"));

        mockMvc.perform(post("/api/invoices/{id}/verify", invoiceId))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("INVOICE_ALREADY_APPROVED"));

        Invoice afterAttempt = invoiceRepository.findById(invoiceId).orElseThrow();
        assertThat(afterAttempt.getVendorName()).isEqualTo("Approved Supplies Ltd");
        assertThat(afterAttempt.getGrandTotal()).isEqualByComparingTo("240.00");
        assertThat(afterAttempt.getReviewStatus()).isEqualTo(ReviewStatus.APPROVED);
        assertThat(afterAttempt.getVerificationStatus()).isEqualTo(VerificationStatus.VALID);
    }

    @Test
    void failedReExtractionAndCapacitySaturationPreserveLastValidSnapshotAndExposeStaleDuplicateAndLumpSum() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        String invoiceNumber = "LS-" + suffix;
        Long invoiceId = uploadSamplePdf("LumpSum Valid " + suffix);

        String lumpSumJson = """
                {
                  "vendorName": "Civic Retainers Ltd",
                  "invoiceNumber": "%s",
                  "invoiceDate": "2026-12-01",
                  "dueDate": "2026-12-30",
                  "currency": "GBP",
                  "subtotal": "500.00",
                  "taxAmount": "100.00",
                  "grandTotal": "600.00",
                  "lineItems": [
                    {"lineNumber": 1, "description": "Annual Legal Retainer", "quantity": null, "unitPrice": null, "lineTotal": "500.00", "isLumpSum": true}
                  ],
                  "uncertainFields": []
                }
                """.formatted(invoiceNumber);
        when(extractionClient.extract(any()))
                .thenReturn(new InvoiceExtractionClient.RawExtractionResponse(lumpSumJson, "PDF_TEXT"));

        mockMvc.perform(post("/api/invoices/{id}/extract", invoiceId)).andExpect(status().isOk());
        mockMvc.perform(post("/api/invoices/{id}/verify", invoiceId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.verificationStatus").value("VALID"))
                .andExpect(jsonPath("$.readyForApproval").value(true))
                .andExpect(jsonPath("$.notVerifiableChecks.length()").value(1))
                .andExpect(jsonPath("$.warnings[0].checkName").value("LUMP_SUM_LINE_ITEM"));

        // Lump-sum warning is persisted & exposed in /issues and /approval-readiness
        mockMvc.perform(get("/api/invoices/{id}/issues", invoiceId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].severity").value("WARNING"))
                .andExpect(jsonPath("$[0].blocksApproval").value(false));

        mockMvc.perform(get("/api/invoices/{id}/approval-readiness", invoiceId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.readyForApproval").value(true))
                .andExpect(jsonPath("$.unverifiedLineItemCount").value(1))
                .andExpect(jsonPath("$.unverifiedLineItemDetails[0]").value(org.hamcrest.Matchers.containsString("Annual Legal Retainer")));

        // Executor saturation -> 503 without overwriting VALID snapshot
        org.mockito.Mockito.doThrow(new AiExtractionException(FailureCategory.CAPACITY_EXHAUSTED, "Queue saturated"))
                .when(extractionClient).extract(any());
        mockMvc.perform(post("/api/invoices/{id}/extract", invoiceId))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.errorCode").value("AI_EXTRACTION_BUSY"));

        // Provider timeout on re-extraction -> 504 while preserving last successful snapshot & recording failure separately
        org.mockito.Mockito.doThrow(new AiExtractionException(FailureCategory.TIMEOUT, "Upstream timeout"))
                .when(extractionClient).extract(any());
        mockMvc.perform(post("/api/invoices/{id}/extract", invoiceId))
                .andExpect(status().isGatewayTimeout())
                .andExpect(jsonPath("$.errorCode").value("AI_EXTRACTION_TIMEOUT"));

        Invoice preserved = invoiceRepository.findById(invoiceId).orElseThrow();
        assertThat(preserved.getVerificationStatus()).isEqualTo(VerificationStatus.VALID);
        assertThat(preserved.getVendorName()).isEqualTo("Civic Retainers Ltd");
        assertThat(preserved.getGrandTotal()).isEqualByComparingTo("600.00");
        assertThat(invoiceItemRepository.findByInvoiceIdOrderByLineNumberAsc(invoiceId)).hasSize(1);
        assertThat(auditLogRepository.findByInvoiceIdOrderByOccurredAtAsc(invoiceId))
                .anyMatch(log -> log.getAction() == AuditAction.EXTRACTION_FAILED
                        && log.getNewValue() != null
                        && log.getNewValue().contains("snapshotPreserved=true"));

        // Upload & extract a new matching invoice -> /approval-readiness detects stale VALID state immediately
        Long duplicateInvoice = uploadSamplePdf("New Duplicate " + suffix);
        org.mockito.Mockito.doReturn(new InvoiceExtractionClient.RawExtractionResponse(lumpSumJson, "PDF_TEXT"))
                .when(extractionClient).extract(any());
        mockMvc.perform(post("/api/invoices/{id}/extract", duplicateInvoice)).andExpect(status().isOk());

        mockMvc.perform(get("/api/invoices/{id}/approval-readiness", invoiceId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.staleVerificationDetected").value(true))
                .andExpect(jsonPath("$.readyForApproval").value(false));
    }

    @Test
    void concurrentExtractionOfSameInvoiceAllowsOneWinnerAndRejectsConflictingWrite() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        Long invoiceId = uploadSamplePdf("Concurrent " + suffix);

        String concurrentJson = """
                {
                  "vendorName": "Concurrent Vendor Ltd",
                  "invoiceNumber": "CONC-%s",
                  "invoiceDate": "2026-12-01",
                  "dueDate": "2026-12-30",
                  "currency": "GBP",
                  "subtotal": "100.00",
                  "taxAmount": "20.00",
                  "grandTotal": "120.00",
                  "lineItems": [
                    {"lineNumber": 1, "description": "Consulting", "quantity": "1.0000", "unitPrice": "100.0000", "lineTotal": "100.00"}
                  ],
                  "uncertainFields": []
                }
                """.formatted(suffix);

        CyclicBarrier barrier = new CyclicBarrier(2);
        when(extractionClient.extract(any())).thenAnswer(invocation -> {
            barrier.await(5, java.util.concurrent.TimeUnit.SECONDS);
            return new InvoiceExtractionClient.RawExtractionResponse(concurrentJson, "PDF_TEXT");
        });

        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<Integer> first = pool.submit(() -> mockMvc.perform(post("/api/invoices/{id}/extract", invoiceId))
                    .andReturn().getResponse().getStatus());
            Future<Integer> second = pool.submit(() -> mockMvc.perform(post("/api/invoices/{id}/extract", invoiceId))
                    .andReturn().getResponse().getStatus());

            List<Integer> statuses = List.of(first.get(), second.get());
            assertThat(statuses).containsExactlyInAnyOrder(200, 409);
        }

        assertThat(invoiceItemRepository.findByInvoiceIdOrderByLineNumberAsc(invoiceId)).hasSize(1);
    }

    private Long uploadSamplePdf(String text) throws Exception {
        byte[] pdfBytes = createSamplePdf(text);
        MvcResult res = mockMvc.perform(multipart("/api/invoices")
                        .file(new MockMultipartFile("file", "sample-" + UUID.randomUUID() + ".pdf", "application/pdf", pdfBytes)))
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode json = JSON.readTree(res.getResponse().getContentAsString());
        return json.get("id").asLong();
    }

    private byte[] createSamplePdf(String text) throws Exception {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                cs.newLineAtOffset(50, 700);
                cs.showText(text);
                cs.endText();
            }
            doc.save(out);
            return out.toByteArray();
        }
    }
}
