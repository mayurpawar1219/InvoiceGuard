package com.invoiceguard.repository;

import com.invoiceguard.entity.AuditLog;
import org.springframework.data.repository.Repository;

import java.util.List;

/**
 * Append-only repository for {@link AuditLog}.
 * Intentionally omits delete and bulk-update methods from {@code CrudRepository}/{@code JpaRepository}.
 */
public interface AuditLogRepository extends Repository<AuditLog, Long> {

    AuditLog save(AuditLog auditLog);

    List<AuditLog> findByInvoiceIdOrderByOccurredAtAsc(Long invoiceId);
}
