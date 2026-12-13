package com.invoiceguard;

import com.invoiceguard.entity.VerificationIssue;
import com.invoiceguard.enums.AuditAction;
import com.invoiceguard.enums.IssueType;
import com.invoiceguard.enums.ReviewStatus;
import com.invoiceguard.enums.VerificationStatus;
import com.invoiceguard.repository.AuditLogRepository;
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
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("mysql-test")
@EnabledIfEnvironmentVariable(named = "MYSQL_TEST_USERNAME", matches = ".+")
@EnabledIfEnvironmentVariable(named = "MYSQL_TEST_PASSWORD", matches = ".+")
class InvoiceReviewMySqlIntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private VerificationIssueRepository issueRepository;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @MockitoBean
    private InvoiceExtractionClient extractionClient;

    @Test
    void fullReviewWorkflowCorrectsIssuesResolvesDuplicatesApprovesAndLogsAuditTrail() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        Long invoiceId = uploadSamplePdf("Phase7 Correction " + suffix);

        // Extract intentionally bad totals: line total 90 != 2 * 50, tax missing
        String flawedJson = """
                {
                  "vendorName": "Northshire Builders",
                  "invoiceNumber": "NB-%s",
                  "invoiceDate": "2026-12-01",
                  "dueDate": "2026-12-30",
                  "currency": "GBP",
                  "subtotal": "100.00",
                  "taxAmount": "20.00",
                  "grandTotal": "120.00",
                  "lineItems": [
                    {"lineNumber": 1, "description": "Paving Stones", "quantity": "2.0000", "unitPrice": "45.0000", "lineTotal": "100.00"}
                  ],
                  "uncertainFields": [
                    {"fieldName": "vendorName", "confidence": 0.55, "reason": "Faded header"}
                  ]
                }
                """.formatted(suffix);
        when(extractionClient.extract(any()))
                .thenReturn(new InvoiceExtractionClient.RawExtractionResponse(flawedJson, "PDF_TEXT"));

        mockMvc.perform(post("/api/invoices/{id}/extract", invoiceId)).andExpect(status().isOk());
        mockMvc.perform(post("/api/invoices/{id}/verify", invoiceId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.verificationStatus").value("VALIDATION_FAILED"));

        // Approval must fail with 409 while blocking issues exist
        mockMvc.perform(post("/api/invoices/{id}/approve", invoiceId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"overrideBlockingIssues\":false}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("APPROVAL_BLOCKED"));

        // Clerk corrects unit price to 50.0000 and confirms vendorName -> re-calculates verification & becomes VALID
        String correctionBody = """
                {
                  "vendorName": "Northshire Builders Ltd",
                  "invoiceNumber": "NB-%s",
                  "invoiceDate": "2026-12-01",
                  "dueDate": "2026-12-30",
                  "currency": "GBP",
                  "subtotal": 100.00,
                  "taxAmount": 20.00,
                  "grandTotal": 120.00,
                  "lineItems": [
                    {"lineNumber": 1, "description": "Paving Stones", "quantity": 2.0000, "unitPrice": 50.0000, "lineTotal": 100.00}
                  ],
                  "correctionReason": "Verified printed invoice unit rate against PO",
                  "performedBy": "Alice Clerk"
                }
                """.formatted(suffix);

        mockMvc.perform(put("/api/invoices/{id}/corrections", invoiceId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(correctionBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.invoice.vendorName").value("Northshire Builders Ltd"))
                .andExpect(jsonPath("$.verification.verificationStatus").value("VALID"))
                .andExpect(jsonPath("$.verification.readyForApproval").value(true));

        // Approve cleanly inside transaction
        mockMvc.perform(post("/api/invoices/{id}/approve", invoiceId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"performedBy\":\"Alice Clerk\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reviewStatus").value("APPROVED"))
                .andExpect(jsonPath("$.verificationStatus").value("VALID"));

        // Invalid repeated transitions (re-approve or reject approved invoice -> 409)
        mockMvc.perform(post("/api/invoices/{id}/approve", invoiceId))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("INVOICE_ALREADY_APPROVED"));

        mockMvc.perform(post("/api/invoices/{id}/reject", invoiceId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Late reject\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("INVOICE_ALREADY_APPROVED"));

        // Audit trail and dashboard stats reflect updates cleanly
        mockMvc.perform(get("/api/invoices/{id}/audit-logs", invoiceId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].action").value(org.hamcrest.Matchers.hasItems(
                        "UPLOADED", "EXTRACTED", "VERIFIED", "FIELD_UPDATED", "APPROVED"
                )));

        mockMvc.perform(get("/api/invoices/stats"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.approved").value(org.hamcrest.Matchers.greaterThanOrEqualTo(1)));

        mockMvc.perform(get("/api/invoices").param("query", "Northshire Builders Ltd"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].vendorName").value("Northshire Builders Ltd"));
    }

    @Test
    void approvalBlocksNewPotentialDuplicateResolvesWithReasonAndSupportsAuthorizedOverride() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        String duplicateJson = """
                {
                  "vendorName": "Council Utilities",
                  "invoiceNumber": "CU-%s",
                  "invoiceDate": "2026-12-01",
                  "dueDate": "2026-12-30",
                  "currency": "GBP",
                  "subtotal": "50.00",
                  "taxAmount": "10.00",
                  "grandTotal": "60.00",
                  "lineItems": [
                    {"lineNumber": 1, "description": "Water Supply", "quantity": "1.0000", "unitPrice": "50.0000", "lineTotal": "50.00"}
                  ],
                  "uncertainFields": []
                }
                """.formatted(suffix);
        when(extractionClient.extract(any()))
                .thenReturn(new InvoiceExtractionClient.RawExtractionResponse(duplicateJson, "PDF_TEXT"));

        Long firstId = uploadSamplePdf("Util First " + suffix);
        mockMvc.perform(post("/api/invoices/{id}/extract", firstId)).andExpect(status().isOk());
        mockMvc.perform(post("/api/invoices/{id}/verify", firstId)).andExpect(status().isOk());

        // Second matching invoice uploaded -> first invoice cannot be approved without resolving duplicate!
        Long secondId = uploadSamplePdf("Util Copy " + suffix);
        mockMvc.perform(post("/api/invoices/{id}/extract", secondId)).andExpect(status().isOk());
        mockMvc.perform(post("/api/invoices/{id}/verify", secondId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.verificationStatus").value("POTENTIAL_DUPLICATE"));

        mockMvc.perform(post("/api/invoices/{id}/approve", firstId))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("APPROVAL_BLOCKED"));

        // Fail closed on second invoice: client-supplied override roles must NEVER bypass blocking issues (HTTP 403)
        mockMvc.perform(post("/api/invoices/{id}/approve", secondId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"overrideBlockingIssues\":true,\"approverRole\":\"ACCOUNTS_CLERK\",\"overrideJustification\":\"Attempt\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("OVERRIDE_NOT_AUTHORIZED"));

        mockMvc.perform(post("/api/invoices/{id}/approve", secondId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"overrideBlockingIssues\":true,\"approverRole\":\"FINANCE_SUPERVISOR\",\"overrideJustification\":\"Emergency dual release authorized\",\"performedBy\":\"CFO Office\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("OVERRIDE_NOT_AUTHORIZED"));

        // Resolve duplicate issue explicitly on firstId -> preserves historical resolved issue and allows clean approval
        VerificationIssue dupIssue = issueRepository.findByInvoiceIdOrderByCreatedAtAsc(firstId).stream()
                .filter(i -> i.getIssueType() == IssueType.POTENTIAL_DUPLICATE)
                .findFirst()
                .orElse(null);
        if (dupIssue == null) {
            mockMvc.perform(post("/api/invoices/{id}/verify", firstId)).andExpect(status().isOk());
            dupIssue = issueRepository.findByInvoiceIdOrderByCreatedAtAsc(firstId).stream()
                    .filter(i -> i.getIssueType() == IssueType.POTENTIAL_DUPLICATE)
                    .findFirst().orElseThrow();
        }

        mockMvc.perform(post("/api/invoices/{id}/issues/{issueId}/resolve", firstId, dupIssue.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Separate meter billing confirmed\",\"performedBy\":\"Bob Clerk\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.resolved").value(true));

        mockMvc.perform(post("/api/invoices/{id}/approve", firstId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reviewStatus").value("APPROVED"));

        // Second invoice remains non-approved and audit log records only client-labeled events without OVERRIDE_APPROVED
        mockMvc.perform(get("/api/invoices/{id}", secondId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reviewStatus").value("REQUIRES_ATTENTION"));

        assertThat(auditLogRepository.findByInvoiceIdOrderByOccurredAtAsc(secondId))
                .noneMatch(log -> log.getAction() == AuditAction.OVERRIDE_APPROVED);
        assertThat(auditLogRepository.findByInvoiceIdOrderByOccurredAtAsc(firstId))
                .anyMatch(log -> log.getAction() == AuditAction.ISSUE_RESOLVED
                        && log.getPerformedBy().equals("UNAUTHENTICATED_CLIENT:Bob Clerk"));
    }

    @Test
    void rejectsInvoiceRequiresReasonAndConcurrentApprovalAllowsOnlyOneWinner() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        String json = """
                {
                  "vendorName": "Concurrent Approver",
                  "invoiceNumber": "CA-%s",
                  "invoiceDate": "2026-12-01",
                  "dueDate": "2026-12-30",
                  "currency": "GBP",
                  "subtotal": "80.00",
                  "taxAmount": "16.00",
                  "grandTotal": "96.00",
                  "lineItems": [
                    {"lineNumber": 1, "description": "Audit Support", "quantity": "1.0000", "unitPrice": "80.0000", "lineTotal": "80.00"}
                  ],
                  "uncertainFields": []
                }
                """.formatted(suffix);
        when(extractionClient.extract(any()))
                .thenReturn(new InvoiceExtractionClient.RawExtractionResponse(json, "PDF_TEXT"));

        Long rejectId = uploadSamplePdf("Reject Target " + suffix);
        mockMvc.perform(post("/api/invoices/{id}/extract", rejectId)).andExpect(status().isOk());

        // Blank rejection reason -> 400 Bad Request
        mockMvc.perform(post("/api/invoices/{id}/reject", rejectId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"   \"}"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/invoices/{id}/reject", rejectId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Duplicate unverified paper bill\",\"performedBy\":\"Clerk 2\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reviewStatus").value("REJECTED"));

        mockMvc.perform(post("/api/invoices/{id}/reject", rejectId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Second reject\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("INVOICE_ALREADY_REJECTED"));

        // Concurrent approval attempts -> exactly one 200 and one 409
        String approveJson = json.replace("CA-" + suffix, "CA-APP-" + suffix);
        when(extractionClient.extract(any()))
                .thenReturn(new InvoiceExtractionClient.RawExtractionResponse(approveJson, "PDF_TEXT"));
        Long approveId = uploadSamplePdf("Concurrent Approve " + suffix);
        mockMvc.perform(post("/api/invoices/{id}/extract", approveId)).andExpect(status().isOk());
        mockMvc.perform(post("/api/invoices/{id}/verify", approveId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.verificationStatus").value("VALID"));

        CyclicBarrier barrier = new CyclicBarrier(2);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<Integer> f1 = pool.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                return mockMvc.perform(post("/api/invoices/{id}/approve", approveId)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"performedBy\":\"Clerk A\"}"))
                        .andReturn().getResponse().getStatus();
            });
            Future<Integer> f2 = pool.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                return mockMvc.perform(post("/api/invoices/{id}/approve", approveId)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"performedBy\":\"Clerk B\"}"))
                        .andReturn().getResponse().getStatus();
            });
            List<Integer> statuses = List.of(f1.get(), f2.get());
            assertThat(statuses).containsExactlyInAnyOrder(200, 409);
        }

        mockMvc.perform(get("/api/invoices/{id}", approveId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reviewStatus").value("APPROVED"));

        // Corrections & re-extraction blocked after approval (409)
        mockMvc.perform(put("/api/invoices/{id}/corrections", approveId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"vendorName\":\"Tampered\",\"subtotal\":80,\"taxAmount\":16,\"grandTotal\":96,\"lineItems\":[{\"lineNumber\":1,\"description\":\"Audit Support\",\"quantity\":1,\"unitPrice\":80,\"lineTotal\":80}]}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("INVOICE_ALREADY_APPROVED"));

        // Concurrent correction requests using same stale expectedVersion -> one 200, one 409
        String corrSetupJson = json.replace("CA-" + suffix, "CA-CORR-" + suffix);
        when(extractionClient.extract(any()))
                .thenReturn(new InvoiceExtractionClient.RawExtractionResponse(corrSetupJson, "PDF_TEXT"));
        Long corrId = uploadSamplePdf("Concurrent Corr " + suffix);
        mockMvc.perform(post("/api/invoices/{id}/extract", corrId)).andExpect(status().isOk());

        long currentVersion = JSON.readTree(
                mockMvc.perform(get("/api/invoices/{id}", corrId)).andReturn().getResponse().getContentAsString()
        ).get("version").asLong();

        String bodyA = """
                {
                  "expectedVersion": %d,
                  "vendorName": "Vendor Winner A",
                  "invoiceNumber": "CA-CORR-%s",
                  "invoiceDate": "2026-12-01",
                  "dueDate": "2026-12-30",
                  "currency": "GBP",
                  "subtotal": 80.00,
                  "taxAmount": 16.00,
                  "grandTotal": 96.00,
                  "lineItems": [{"lineNumber": 1, "description": "Audit A", "quantity": 1, "unitPrice": 80, "lineTotal": 80}],
                  "performedBy": "Clerk A"
                }
                """.formatted(currentVersion, suffix);
        String bodyB = bodyA.replace("Vendor Winner A", "Vendor Loser B").replace("Clerk A", "Clerk B");

        CyclicBarrier corrBarrier = new CyclicBarrier(2);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<Integer> c1 = pool.submit(() -> {
                corrBarrier.await(5, TimeUnit.SECONDS);
                return mockMvc.perform(put("/api/invoices/{id}/corrections", corrId)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(bodyA))
                        .andReturn().getResponse().getStatus();
            });
            Future<Integer> c2 = pool.submit(() -> {
                corrBarrier.await(5, TimeUnit.SECONDS);
                return mockMvc.perform(put("/api/invoices/{id}/corrections", corrId)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(bodyB))
                        .andReturn().getResponse().getStatus();
            });
            List<Integer> corrStatuses = List.of(c1.get(), c2.get());
            assertThat(corrStatuses).containsExactlyInAnyOrder(200, 409);
        }
    }

    private Long uploadSamplePdf(String text) throws Exception {
        byte[] pdfBytes = createSamplePdf(text);
        MvcResult res = mockMvc.perform(multipart("/api/invoices")
                        .file(new MockMultipartFile("file", "sample-" + UUID.randomUUID() + ".pdf", "application/pdf", pdfBytes)))
                .andExpect(status().isCreated())
                .andReturn();
        return JSON.readTree(res.getResponse().getContentAsString()).get("id").asLong();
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