package com.invoiceguard.repository;

import com.invoiceguard.entity.InvoiceItem;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface InvoiceItemRepository extends JpaRepository<InvoiceItem, Long> {

    List<InvoiceItem> findByInvoiceIdOrderByLineNumberAsc(Long invoiceId);

    long countByInvoiceId(Long invoiceId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM InvoiceItem item WHERE item.invoice.id = :invoiceId")
    void deleteByInvoiceId(@Param("invoiceId") Long invoiceId);
}
