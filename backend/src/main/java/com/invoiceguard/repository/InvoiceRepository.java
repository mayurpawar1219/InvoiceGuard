package com.invoiceguard.repository;

import com.invoiceguard.entity.Invoice;
import com.invoiceguard.enums.ReviewStatus;
import com.invoiceguard.enums.VerificationStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface InvoiceRepository extends JpaRepository<Invoice, Long> {

    Optional<Invoice> findByIdAndArchivedFalse(Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT i FROM Invoice i WHERE i.id = :id")
    Optional<Invoice> findByIdWithWriteLock(@Param("id") Long id);

    Page<Invoice> findByArchivedFalse(Pageable pageable);

    Page<Invoice> findByArchivedFalseAndVerificationStatus(VerificationStatus verificationStatus, Pageable pageable);

    Page<Invoice> findByArchivedFalseAndReviewStatus(ReviewStatus reviewStatus, Pageable pageable);

    Page<Invoice> findByArchivedFalseAndVerificationStatusAndReviewStatus(
            VerificationStatus verificationStatus,
            ReviewStatus reviewStatus,
            Pageable pageable
    );

    @Query("""
            SELECT i FROM Invoice i
            WHERE i.archived = false
              AND (:verificationStatus IS NULL OR i.verificationStatus = :verificationStatus)
              AND (:reviewStatus IS NULL OR i.reviewStatus = :reviewStatus)
              AND (
                   LOWER(COALESCE(i.vendorName, '')) LIKE LOWER(CONCAT('%', :query, '%'))
                OR LOWER(COALESCE(i.invoiceNumber, '')) LIKE LOWER(CONCAT('%', :query, '%'))
                OR LOWER(i.originalFileName) LIKE LOWER(CONCAT('%', :query, '%'))
              )
            """)
    Page<Invoice> searchActiveInvoices(
            @Param("verificationStatus") VerificationStatus verificationStatus,
            @Param("reviewStatus") ReviewStatus reviewStatus,
            @Param("query") String query,
            Pageable pageable
    );

    long countByArchivedFalse();

    long countByArchivedFalseAndReviewStatus(ReviewStatus reviewStatus);

    List<Invoice> findByNormalizedVendorNameAndNormalizedInvoiceNumberAndArchivedFalse(
            String normalizedVendorName,
            String normalizedInvoiceNumber
    );

    boolean existsByFileSha256AndArchivedFalse(String fileSha256);
}
