package com.dati.permission.domain.model;

import lombok.Data;

import java.time.Instant;

/** Row filter for one table; the predicate references columns, system variables and user attributes. */
@Data
public class RowPolicy {

    private String id;

    private String dataSourceId;

    private String schema;

    private String tableName;

    private String predicate;

    private boolean enabled = true;

    private String description;

    private String createdBy;

    private Instant createdAt;

    private String updatedBy;

    private Instant updatedAt;
}
