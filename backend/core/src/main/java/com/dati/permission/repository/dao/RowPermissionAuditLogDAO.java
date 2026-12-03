package com.dati.permission.repository.dao;

import com.dati.permission.domain.model.AuditTargetType;
import com.dati.permission.repository.po.RowPermissionAuditLogPO;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface RowPermissionAuditLogDAO extends JpaRepository<RowPermissionAuditLogPO, String> {

    List<RowPermissionAuditLogPO> findByTargetTypeAndTargetIdOrderByCreatedAtAsc(
            AuditTargetType targetType, String targetId);
}
