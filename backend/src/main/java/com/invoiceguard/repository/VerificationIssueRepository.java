package com.invoiceguard.repository;

import com.invoiceguard.entity.VerificationIssue;
import com.invoiceguard.enums.IssueType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

public interface VerificationIssueRepository extends JpaRepository<VerificationIssue, Long> {

    List<VerificationIssue> findByInvoiceIdOrderByCreatedAtAsc(Long invoiceId);

    List<VerificationIssue> findByInvoiceIdAndResolvedFalseAndBlocksApprovalTrueOrderByCreatedAtAsc(Long invoiceId);

    boolean existsByInvoiceIdAndResolvedFalseAndBlocksApprovalTrue(Long invoiceId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM VerificationIssue issue WHERE issue.invoice.id = :invoiceId AND issue.resolved = false AND issue.issueType IN :issueTypes")
    void deleteUnresolvedByInvoiceIdAndIssueTypes(
            @Param("invoiceId") Long invoiceId,
            @Param("issueTypes") Collection<IssueType> issueTypes
    );
}
