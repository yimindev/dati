package com.dati.permission.repository.mapper;

import com.dati.permission.domain.model.RowPermissionAuditLog;
import com.dati.permission.repository.po.RowPermissionAuditLogPO;

public final class RowPermissionAuditLogMapper {

    private RowPermissionAuditLogMapper() {}

    public static RowPermissionAuditLogPO toPO(RowPermissionAuditLog log) {
        RowPermissionAuditLogPO po = new RowPermissionAuditLogPO();
        po.setId(log.getId());
        po.setTargetType(log.getTargetType());
        po.setTargetId(log.getTargetId());
        po.setTargetKey(log.getTargetKey());
        po.setAction(log.getAction());
        po.setOldValue(log.getOldValue());
        po.setNewValue(log.getNewValue());
        po.setOperatorId(log.getOperatorId());
        po.setOperatorName(log.getOperatorName());
        po.setCreatedAt(log.getCreatedAt());
        return po;
    }

    public static RowPermissionAuditLog toModel(RowPermissionAuditLogPO po) {
        RowPermissionAuditLog log = new RowPermissionAuditLog();
        log.setId(po.getId());
        log.setTargetType(po.getTargetType());
        log.setTargetId(po.getTargetId());
        log.setTargetKey(po.getTargetKey());
        log.setAction(po.getAction());
        log.setOldValue(po.getOldValue());
        log.setNewValue(po.getNewValue());
        log.setOperatorId(po.getOperatorId());
        log.setOperatorName(po.getOperatorName());
        log.setCreatedAt(po.getCreatedAt());
        return log;
    }
}
