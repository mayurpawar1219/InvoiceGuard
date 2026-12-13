package com.invoiceguard.dto.response;

import com.invoiceguard.entity.AuditLog;
import com.invoiceguard.enums.AuditAction;

import java.time.Instant;

public record AuditLogResponse(
        Long id,
        AuditAction action,
        String previousValue,
        String newValue,
        String performedBy,
        Instant occurredAt
) {
    public static AuditLogResponse from(AuditLog log) {
        return new AuditLogResponse(
                log.getId(),
                log.getAction(),
                log.getPreviousValue(),
                log.getNewValue(),
                log.getPerformedBy(),
                log.getOccurredAt()
        );
    }
}