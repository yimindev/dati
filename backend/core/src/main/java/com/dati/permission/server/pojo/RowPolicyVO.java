package com.dati.permission.server.pojo;

import com.dati.permission.domain.model.RowPolicyStatus;
import lombok.Data;

import java.time.Instant;
import java.util.List;

@Data
public class RowPolicyVO {

    private String id;

    private String schema;

    private String table;

    private String tableId;

    private RowPolicyStatus status;

    private boolean enabled;

    private String predicate;

    private String description;

    private List<String> referencedAttributes;

    private Instant createdAt;

    private Instant updatedAt;
}
