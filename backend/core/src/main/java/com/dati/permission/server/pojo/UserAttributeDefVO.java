package com.dati.permission.server.pojo;

import com.dati.permission.domain.model.UserAttributeType;
import lombok.Data;

import java.time.Instant;

@Data
public class UserAttributeDefVO {

    private String id;

    private String key;

    private String displayName;

    private UserAttributeType type;

    private String description;

    private long usageCount;

    private Instant createdAt;

    private Instant updatedAt;
}
