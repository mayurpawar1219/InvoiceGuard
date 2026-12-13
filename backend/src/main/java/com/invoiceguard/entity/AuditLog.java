package com.invoiceguard.entity;

import com.invoiceguard.enums.AuditAction;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.Objects;

@Entity
@Table(name = "audit_logs")
public class AuditLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "invoice_id", nullable = false, updatable = false)
    private Invoice invoice;

    @Enumerated(EnumType.STRING)
    @Column(name = "action", nullable = false, updatable = false, length = 50)
    private AuditAction action;

    @Column(name = "previous_value", updatable = false, columnDefinition = "TEXT")
    private String previousValue;

    @Column(name = "new_value", updatable = false, columnDefinition = "TEXT")
    private String newValue;

    @Column(name = "performed_by", nullable = false, updatable = false, length = 120)
    private String performedBy;

    @Column(name = "occurred_at", nullable = false, updatable = false, columnDefinition = "DATETIME(6)")
    private Instant occurredAt;

    protected AuditLog() {
        // Required by JPA
    }

    private AuditLog(
            Invoice invoice,
            AuditAction action,
            String previousValue,
            String newValue,
            String performedBy
    ) {
        this.invoice = Objects.requireNonNull(invoice, "invoice must not be null");
        this.action = Objects.requireNonNull(action, "action must not be null");
        this.previousValue = previousValue;
        this.newValue = newValue;
        if (performedBy == null || performedBy.isBlank()) {
            throw new IllegalArgumentException("performedBy must not be blank");
        }
        this.performedBy = performedBy;
    }

    public static AuditLog record(
            Invoice invoice,
            AuditAction action,
            String previousValue,
            String newValue,
            String performedBy
    ) {
        return new AuditLog(invoice, action, previousValue, newValue, performedBy);
    }

    @PrePersist
    void onCreate() {
        if (this.occurredAt == null) {
            this.occurredAt = Instant.now();
        }
    }

    public Long getId() {
        return id;
    }

    public Invoice getInvoice() {
        return invoice;
    }

    public AuditAction getAction() {
        return action;
    }

    public String getPreviousValue() {
        return previousValue;
    }

    public String getNewValue() {
        return newValue;
    }

    public String getPerformedBy() {
        return performedBy;
    }

    public Instant getOccurredAt() {
        return occurredAt;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof AuditLog that)) {
            return false;
        }
        return id != null && id.equals(that.id);
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }
}
