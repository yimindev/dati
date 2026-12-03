package com.dati.permission.repository.mapper;

import com.dati.permission.domain.model.UserAttributeValue;
import com.dati.permission.repository.po.UserAttributeValuePO;

public final class UserAttributeValueMapper {

    private UserAttributeValueMapper() {}

    public static UserAttributeValuePO toPO(UserAttributeValue value) {
        UserAttributeValuePO po = new UserAttributeValuePO();
        po.setId(value.getId());
        po.setUserId(value.getUserId());
        po.setAttributeId(value.getAttributeId());
        po.setValueText(value.getValueText());
        po.setCreatedBy(value.getCreatedBy());
        po.setCreatedAt(value.getCreatedAt());
        po.setUpdatedBy(value.getUpdatedBy());
        po.setUpdatedAt(value.getUpdatedAt());
        return po;
    }

    public static UserAttributeValue toModel(UserAttributeValuePO po) {
        UserAttributeValue value = new UserAttributeValue();
        value.setId(po.getId());
        value.setUserId(po.getUserId());
        value.setAttributeId(po.getAttributeId());
        value.setValueText(po.getValueText());
        value.setCreatedBy(po.getCreatedBy());
        value.setCreatedAt(po.getCreatedAt());
        value.setUpdatedBy(po.getUpdatedBy());
        value.setUpdatedAt(po.getUpdatedAt());
        return value;
    }
}
