package com.dati.permission.repository.mapper;

import com.dati.permission.domain.model.RowPolicy;
import com.dati.permission.repository.po.RowPolicyPO;

public final class RowPolicyMapper {

    private RowPolicyMapper() {}

    public static RowPolicyPO toPO(RowPolicy policy) {
        RowPolicyPO po = new RowPolicyPO();
        po.setId(policy.getId());
        po.setDataSourceId(policy.getDataSourceId());
        po.setSchemaName(policy.getSchema());
        po.setTableName(policy.getTableName());
        po.setPredicate(policy.getPredicate());
        po.setEnabled(policy.isEnabled());
        po.setDescription(policy.getDescription());
        po.setCreatedBy(policy.getCreatedBy());
        po.setCreatedAt(policy.getCreatedAt());
        po.setUpdatedBy(policy.getUpdatedBy());
        po.setUpdatedAt(policy.getUpdatedAt());
        return po;
    }

    public static RowPolicy toModel(RowPolicyPO po) {
        RowPolicy policy = new RowPolicy();
        policy.setId(po.getId());
        policy.setDataSourceId(po.getDataSourceId());
        policy.setSchema(po.getSchemaName());
        policy.setTableName(po.getTableName());
        policy.setPredicate(po.getPredicate());
        policy.setEnabled(po.isEnabled());
        policy.setDescription(po.getDescription());
        policy.setCreatedBy(po.getCreatedBy());
        policy.setCreatedAt(po.getCreatedAt());
        policy.setUpdatedBy(po.getUpdatedBy());
        policy.setUpdatedAt(po.getUpdatedAt());
        return policy;
    }
}
