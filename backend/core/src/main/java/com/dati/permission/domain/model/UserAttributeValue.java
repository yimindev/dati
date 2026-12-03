package com.dati.permission.domain.model;

import lombok.Data;

import java.time.Instant;

/** Stored value of one attribute for one user; the absence of a row means the attribute is unset. */
@Data
public class UserAttributeValue {

    private String id;

    private String userId;

    private String attributeId;

    private String valueText;

    private String createdBy;

    private Instant createdAt;

    private String updatedBy;

    private Instant updatedAt;
}
