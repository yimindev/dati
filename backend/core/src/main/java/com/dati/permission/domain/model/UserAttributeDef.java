package com.dati.permission.domain.model;

import lombok.Data;

import java.time.Instant;

/** Definition of a user attribute referenced by row policy predicates as {@code _attr.<key>}. */
@Data
public class UserAttributeDef {

    private String id;

    private String key;

    private String displayName;

    private UserAttributeType type;

    private String description;

    private String createdBy;

    private Instant createdAt;

    private String updatedBy;

    private Instant updatedAt;
}
