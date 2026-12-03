package com.dati.permission.repository.po;

import com.dati.base.pojo.BasePO;
import com.dati.permission.domain.model.AuditAction;
import com.dati.permission.domain.model.AuditTargetType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name = "row_permission_audit_log",
        indexes = {
                @Index(name = "idx_row_permission_audit_target", columnList = "target_type,target_id"),
                @Index(name = "idx_row_permission_audit_created", columnList = "created_at")
        })
public class RowPermissionAuditLogPO extends BasePO {

    @Enumerated(EnumType.STRING)
    @Column(name = "target_type", length = 32, nullable = false)
    private AuditTargetType targetType;

    @Column(name = "target_id", length = 36)
    private String targetId;

    @Column(name = "target_key", length = 128)
    private String targetKey;

    @Enumerated(EnumType.STRING)
    @Column(length = 16, nullable = false)
    private AuditAction action;

    @Column(name = "old_value", columnDefinition = "text")
    private String oldValue;

    @Column(name = "new_value", columnDefinition = "text")
    private String newValue;

    @Column(name = "operator_id", length = 64)
    private String operatorId;

    @Column(name = "operator_name", length = 64)
    private String operatorName;
}
