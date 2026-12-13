package com.invoiceguard.entity;

import com.invoiceguard.enums.ReviewStatus;
import com.invoiceguard.enums.VerificationStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import org.hibernate.annotations.Generated;
import org.hibernate.generator.EventType;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;

@Entity
@Table(name = "invoices")
public class Invoice {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "vendor_name", length = 255)
    private String vendorName;

    @Column(name = "normalized_vendor_name", length = 255)
    private String normalizedVendorName;

    @Column(name = "invoice_number", length = 100)
    private String invoiceNumber;

    @Column(name = "normalized_invoice_number", length = 100)
    private String normalizedInvoiceNumber;

    @Column(name = "invoice_date")
    private LocalDate invoiceDate;

    @Column(name = "due_date")
    private LocalDate dueDate;

    @Column(name = "currency", length = 3, columnDefinition = "CHAR(3)")
    private String currency;

    @Column(name = "subtotal", precision = 19, scale = 2)
    private BigDecimal subtotal;

    @Column(name = "tax_amount", precision = 19, scale = 2)
    private BigDecimal taxAmount;

    @Column(name = "grand_total", precision = 19, scale = 2)
    private BigDecimal grandTotal;

    @Enumerated(EnumType.STRING)
    @Column(name = "verification_status", nullable = false, length = 40)
    private VerificationStatus verificationStatus;

    @Enumerated(EnumType.STRING)
    @Column(name = "review_status", nullable = false, length = 40)
    private ReviewStatus reviewStatus;

    @Column(name = "original_file_name", nullable = false, length = 255)
    private String originalFileName;

    @Column(name = "stored_file_path", nullable = false, length = 512)
    private String storedFilePath;

    @Column(name = "content_type", nullable = false, length = 100)
    private String contentType;

    @Column(name = "file_size_bytes", nullable = false)
    private long fileSizeBytes;

    @Column(name = "file_sha256", nullable = false, length = 64, columnDefinition = "CHAR(64)")
    private String fileSha256;

    @Column(name = "archived", nullable = false)
    private boolean archived;

    @Column(name = "archived_at", columnDefinition = "DATETIME(6)")
    private Instant archivedAt;

    @Generated(event = {EventType.INSERT, EventType.UPDATE})
    @Column(name = "active_file_sha256", insertable = false, updatable = false, length = 64, columnDefinition = "CHAR(64)")
    private String activeFileSha256;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    @Column(name = "created_at", nullable = false, updatable = false, columnDefinition = "DATETIME(6)")
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false, columnDefinition = "DATETIME(6)")
    private Instant updatedAt;

    protected Invoice() {
        // Required by JPA
    }

    private Invoice(
            String originalFileName,
            String storedFilePath,
            String contentType,
            long fileSizeBytes,
            String fileSha256
    ) {
        if (fileSizeBytes <= 0) {
            throw new IllegalArgumentException("fileSizeBytes must be positive");
        }
        this.originalFileName = Objects.requireNonNull(originalFileName, "originalFileName must not be null");
        this.storedFilePath = Objects.requireNonNull(storedFilePath, "storedFilePath must not be null");
        this.contentType = Objects.requireNonNull(contentType, "contentType must not be null");
        this.fileSizeBytes = fileSizeBytes;
        this.fileSha256 = Objects.requireNonNull(fileSha256, "fileSha256 must not be null");
        this.verificationStatus = VerificationStatus.PENDING_EXTRACTION;
        this.reviewStatus = ReviewStatus.PENDING_REVIEW;
        this.archived = false;
    }

    public static Invoice createUploaded(
            String originalFileName,
            String storedFilePath,
            String contentType,
            long fileSizeBytes,
            String fileSha256
    ) {
        return new Invoice(originalFileName, storedFilePath, contentType, fileSizeBytes, fileSha256);
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        this.createdAt = now;
        this.updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        this.updatedAt = Instant.now();
    }

    public void archive(Instant archivedAt) {
        if (this.archived) {
            throw new IllegalStateException("Invoice is already archived");
        }
        this.archived = true;
        this.archivedAt = Objects.requireNonNull(archivedAt, "archivedAt must not be null");
    }

    public void assignNormalizedIdentity(
            String vendorName,
            String normalizedVendorName,
            String invoiceNumber,
            String normalizedInvoiceNumber
    ) {
        this.vendorName = vendorName;
        this.normalizedVendorName = normalizedVendorName;
        this.invoiceNumber = invoiceNumber;
        this.normalizedInvoiceNumber = normalizedInvoiceNumber;
    }

    public void updateStatuses(VerificationStatus verificationStatus, ReviewStatus reviewStatus) {
        this.verificationStatus = Objects.requireNonNull(verificationStatus, "verificationStatus must not be null");
        this.reviewStatus = Objects.requireNonNull(reviewStatus, "reviewStatus must not be null");
    }

    public void applyExtraction(
            String vendorName,
            String normalizedVendorName,
            String invoiceNumber,
            String normalizedInvoiceNumber,
            LocalDate invoiceDate,
            LocalDate dueDate,
            String currency,
            BigDecimal subtotal,
            BigDecimal taxAmount,
            BigDecimal grandTotal
    ) {
        this.vendorName = vendorName;
        this.normalizedVendorName = normalizedVendorName;
        this.invoiceNumber = invoiceNumber;
        this.normalizedInvoiceNumber = normalizedInvoiceNumber;
        this.invoiceDate = invoiceDate;
        this.dueDate = dueDate;
        this.currency = currency;
        this.subtotal = subtotal;
        this.taxAmount = taxAmount;
        this.grandTotal = grandTotal;
    }

    public Long getId() {
        return id;
    }

    public String getVendorName() {
        return vendorName;
    }

    public String getNormalizedVendorName() {
        return normalizedVendorName;
    }

    public String getInvoiceNumber() {
        return invoiceNumber;
    }

    public String getNormalizedInvoiceNumber() {
        return normalizedInvoiceNumber;
    }

    public LocalDate getInvoiceDate() {
        return invoiceDate;
    }

    public LocalDate getDueDate() {
        return dueDate;
    }

    public String getCurrency() {
        return currency;
    }

    public BigDecimal getSubtotal() {
        return subtotal;
    }

    public BigDecimal getTaxAmount() {
        return taxAmount;
    }

    public BigDecimal getGrandTotal() {
        return grandTotal;
    }

    public VerificationStatus getVerificationStatus() {
        return verificationStatus;
    }

    public ReviewStatus getReviewStatus() {
        return reviewStatus;
    }

    public String getOriginalFileName() {
        return originalFileName;
    }

    public String getStoredFilePath() {
        return storedFilePath;
    }

    public String getContentType() {
        return contentType;
    }

    public long getFileSizeBytes() {
        return fileSizeBytes;
    }

    public String getFileSha256() {
        return fileSha256;
    }

    public boolean isArchived() {
        return archived;
    }

    public Instant getArchivedAt() {
        return archivedAt;
    }

    public String getActiveFileSha256() {
        return activeFileSha256;
    }

    public Long getVersion() {
        return version;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof Invoice that)) {
            return false;
        }
        return id != null && id.equals(that.id);
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }
}
