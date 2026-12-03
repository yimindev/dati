package com.dati.permission.domain.model;

import lombok.Data;

import java.time.Instant;

/** Append-only audit entry for attribute and row policy changes. */
@Data
public class RowPermissionAuditLog {

    private String id;

    private AuditTargetType targetType;

    private String targetId;

    private String targetKey;

    private AuditAction action;

    private String oldValue;

    private String newValue;

    private String operatorId;

    private String operatorName;

    private Instant createdAt;
}
