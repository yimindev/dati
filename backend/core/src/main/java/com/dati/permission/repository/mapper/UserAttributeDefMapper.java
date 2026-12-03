package com.dati.permission.repository.mapper;

import com.dati.permission.domain.model.UserAttributeDef;
import com.dati.permission.repository.po.UserAttributeDefPO;

public final class UserAttributeDefMapper {

    private UserAttributeDefMapper() {}

    public static UserAttributeDefPO toPO(UserAttributeDef def) {
        UserAttributeDefPO po = new UserAttributeDefPO();
        po.setId(def.getId());
        po.setAttributeKey(def.getKey());
        po.setDisplayName(def.getDisplayName());
        po.setAttributeType(def.getType());
        po.setDescription(def.getDescription());
        po.setCreatedBy(def.getCreatedBy());
        po.setCreatedAt(def.getCreatedAt());
        po.setUpdatedBy(def.getUpdatedBy());
        po.setUpdatedAt(def.getUpdatedAt());
        return po;
    }

    public static UserAttributeDef toModel(UserAttributeDefPO po) {
        UserAttributeDef def = new UserAttributeDef();
        def.setId(po.getId());
        def.setKey(po.getAttributeKey());
        def.setDisplayName(po.getDisplayName());
        def.setType(po.getAttributeType());
        def.setDescription(po.getDescription());
        def.setCreatedBy(po.getCreatedBy());
        def.setCreatedAt(po.getCreatedAt());
        def.setUpdatedBy(po.getUpdatedBy());
        def.setUpdatedAt(po.getUpdatedAt());
        return def;
    }
}
