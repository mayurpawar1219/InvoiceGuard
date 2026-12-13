package com.invoiceguard.repository;

import com.invoiceguard.entity.AuditLog;
import com.invoiceguard.entity.Invoice;
import com.invoiceguard.entity.InvoiceItem;
import com.invoiceguard.entity.VerificationIssue;
import com.invoiceguard.enums.AuditAction;
import com.invoiceguard.enums.IssueSeverity;
import com.invoiceguard.enums.IssueType;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Integration tests running Flyway V1__init_schema.sql and Hibernate ddl-auto=validate
 * against an actual MySQL 8 instance.
 *
 * Requires MYSQL_TEST_USERNAME and MYSQL_TEST_PASSWORD environment variables.
 */
@SpringBootTest
@ActiveProfiles("mysql-test")
@EnabledIfEnvironmentVariable(named = "MYSQL_TEST_USERNAME", matches = ".+")
@EnabledIfEnvironmentVariable(named = "MYSQL_TEST_PASSWORD", matches = ".+")
class MySqlSchemaIntegrationTest {

    @Autowired
    private InvoiceRepository invoiceRepository;

    @Autowired
    private InvoiceItemRepository invoiceItemRepository;

    @Autowired
    private VerificationIssueRepository verificationIssueRepository;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private EntityManager entityManager;

    @Test
    void schemaValidatesAndInstantRoundTripsInUtcDatetime6() {
        String hash = randomSha256();
        Invoice saved = invoiceRepository.saveAndFlush(
                Invoice.createUploaded("utc-test.pdf", "storage/" + hash + ".pdf", "application/pdf", 1200L, hash)
        );

        entityManager.clear();
        Invoice reloaded = invoiceRepository.findByIdAndArchivedFalse(saved.getId()).orElseThrow();

        assertThat(reloaded.getCreatedAt()).isNotNull();
        assertThat(reloaded.getUpdatedAt()).isNotNull();
        assertThat(reloaded.getActiveFileSha256()).isEqualTo(hash);
    }

    @Test
    void activeSha256UniqueConstraintBlocksDuplicatesAndReleasesOnArchive() {
        String hash = randomSha256();

        Invoice first = invoiceRepository.saveAndFlush(
                Invoice.createUploaded("invoice-a.pdf", "storage/a.pdf", "application/pdf", 1000L, hash)
        );

        Invoice duplicateActive = Invoice.createUploaded("invoice-b.pdf", "storage/b.pdf", "application/pdf", 1000L, hash);
        assertThatThrownBy(() -> invoiceRepository.saveAndFlush(duplicateActive))
                .isInstanceOf(DataIntegrityViolationException.class);

        first.archive(Instant.now());
        Invoice archived = invoiceRepository.saveAndFlush(first);
        assertThat(archived.getActiveFileSha256()).isNull();

        Invoice reuploaded = invoiceRepository.saveAndFlush(
                Invoice.createUploaded("invoice-c.pdf", "storage/c.pdf", "application/pdf", 1000L, hash)
        );
        assertThat(reuploaded.getActiveFileSha256()).isEqualTo(hash);

        reuploaded.archive(Instant.now());
        invoiceRepository.saveAndFlush(reuploaded);

        Integer archivedCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM invoices WHERE file_sha256 = ? AND archived = 1 AND active_file_sha256 IS NULL",
                Integer.class,
                hash
        );
        assertThat(archivedCount).isEqualTo(2);
    }

    @Test
    void concurrentIdenticalSha256InsertsAllowOnlyOneWinner() throws Exception {
        String sharedHash = randomSha256();
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Callable<Boolean> uploadTask = () -> {
                ready.countDown();
                start.await();
                try {
                    invoiceRepository.saveAndFlush(
                            Invoice.createUploaded("race.pdf", "storage/" + UUID.randomUUID() + ".pdf", "application/pdf", 900L, sharedHash)
                    );
                    return true;
                } catch (DataIntegrityViolationException ex) {
                    return false;
                }
            };

            Future<Boolean> first = pool.submit(uploadTask);
            Future<Boolean> second = pool.submit(uploadTask);
            ready.await();
            start.countDown();

            int successes = (first.get() ? 1 : 0) + (second.get() ? 1 : 0);
            assertThat(successes).isEqualTo(1);
        }
    }

    @Test
    void normalizedVendorAndInvoiceNumberAllowPotentialDuplicatesWithBinaryCollation() {
        String vendor = "ACME SUPPLIES & CO";
        String invoiceNo = "INV-2026-900-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();

        Invoice scanOne = Invoice.createUploaded("scan1.pdf", "storage/s1.pdf", "application/pdf", 800L, randomSha256());
        scanOne.assignNormalizedIdentity("Acme Supplies & Co.", vendor, invoiceNo.toLowerCase(), invoiceNo);
        invoiceRepository.saveAndFlush(scanOne);

        Invoice scanTwo = Invoice.createUploaded("scan2.jpg", "storage/s2.jpg", "image/jpeg", 950L, randomSha256());
        scanTwo.assignNormalizedIdentity("ACME SUPPLIES & CO.", vendor, invoiceNo, invoiceNo);
        invoiceRepository.saveAndFlush(scanTwo);

        List<Invoice> exactMatches = invoiceRepository
                .findByNormalizedVendorNameAndNormalizedInvoiceNumberAndArchivedFalse(vendor, invoiceNo);
        assertThat(exactMatches).hasSize(2);

        List<Invoice> wrongCaseMatches = invoiceRepository
                .findByNormalizedVendorNameAndNormalizedInvoiceNumberAndArchivedFalse(vendor.toLowerCase(), invoiceNo);
        assertThat(wrongCaseMatches).isEmpty();
    }

    @Test
    void blockingIssuesOrderedItemsAndAppendOnlyAuditBehaviorAreEnforced() {
        Invoice invoice = invoiceRepository.saveAndFlush(
                Invoice.createUploaded("lines.pdf", "storage/lines.pdf", "application/pdf", 1500L, randomSha256())
        );

        invoiceItemRepository.saveAllAndFlush(List.of(
                new InvoiceItem(invoice, 2, "Second line", new BigDecimal("1.0000"), new BigDecimal("10.0000"), new BigDecimal("10.00")),
                new InvoiceItem(invoice, 1, null, new BigDecimal("3.0000"), new BigDecimal("5.5000"), new BigDecimal("16.50"))
        ));

        List<InvoiceItem> ordered = invoiceItemRepository.findByInvoiceIdOrderByLineNumberAsc(invoice.getId());
        assertThat(ordered).extracting(InvoiceItem::getLineNumber).containsExactly(1, 2);
        assertThat(ordered.getFirst().getDescription()).isNull();

        VerificationIssue blockingIssue = verificationIssueRepository.saveAndFlush(
                VerificationIssue.create(
                        invoice,
                        "currency",
                        IssueType.UNKNOWN_CURRENCY,
                        IssueSeverity.ERROR,
                        "Currency is missing on invoice",
                        true
                )
        );
        assertThat(verificationIssueRepository.existsByInvoiceIdAndResolvedFalseAndBlocksApprovalTrue(invoice.getId()))
                .isTrue();

        blockingIssue.resolve(Instant.now());
        verificationIssueRepository.saveAndFlush(blockingIssue);
        assertThat(verificationIssueRepository.existsByInvoiceIdAndResolvedFalseAndBlocksApprovalTrue(invoice.getId()))
                .isFalse();

        auditLogRepository.save(AuditLog.record(invoice, AuditAction.UPLOADED, null, "PENDING_EXTRACTION", "SYSTEM"));
        auditLogRepository.save(AuditLog.record(invoice, AuditAction.ISSUE_RESOLVED, "unresolved", "justified", "CLERK_1"));

        List<AuditLog> logs = auditLogRepository.findByInvoiceIdOrderByOccurredAtAsc(invoice.getId());
        assertThat(logs).extracting(AuditLog::getAction).containsExactly(AuditAction.UPLOADED, AuditAction.ISSUE_RESOLVED);

        assertThatThrownBy(() -> jdbcTemplate.update("DELETE FROM invoices WHERE id = ?", invoice.getId()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    private static String randomSha256() {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest(UUID.randomUUID().toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(bytes);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }
}
