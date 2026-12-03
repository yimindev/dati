package com.dati.permission.server.pojo;

import com.dati.permission.domain.model.UserAttributeType;
import lombok.Data;

@Data
public class RowPolicyPreviewAttributeVO {

    private String key;

    private String displayName;

    private UserAttributeType type;

    private String value;

    private boolean set;
}
