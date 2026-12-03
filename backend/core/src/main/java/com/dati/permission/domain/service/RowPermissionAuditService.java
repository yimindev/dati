package com.dati.permission.domain.service;

import com.dati.auth.authentication.User;
import com.dati.base.RequestContext;
import com.dati.common.JsonUtils;
import com.dati.permission.domain.model.AuditAction;
import com.dati.permission.domain.model.AuditTargetType;
import com.dati.permission.domain.model.RowPermissionAuditLog;
import com.dati.permission.repository.dao.RowPermissionAuditLogDAO;
import com.dati.permission.repository.mapper.RowPermissionAuditLogMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Append-only audit trail for attribute and row policy changes.
 * Attribute value entries use the user id as target id and the attribute key as target key.
 */
@Service
public class RowPermissionAuditService {

    private final RowPermissionAuditLogDAO auditLogDAO;

    public RowPermissionAuditService(RowPermissionAuditLogDAO auditLogDAO) {
        this.auditLogDAO = auditLogDAO;
    }

    @Transactional
    public void record(AuditTargetType targetType, String targetId, String targetKey,
                       AuditAction action, Object oldValue, Object newValue) {
        User operator = RequestContext.getUser();
        RowPermissionAuditLog log = new RowPermissionAuditLog();
        log.setTargetType(targetType);
        log.setTargetId(targetId);
        log.setTargetKey(targetKey);
        log.setAction(action);
        log.setOldValue(oldValue == null ? null : JsonUtils.toJson(oldValue));
        log.setNewValue(newValue == null ? null : JsonUtils.toJson(newValue));
        if (operator != null) {
            log.setOperatorId(operator.getId());
            log.setOperatorName(operator.getName());
        }
        auditLogDAO.save(RowPermissionAuditLogMapper.toPO(log));
    }
}
