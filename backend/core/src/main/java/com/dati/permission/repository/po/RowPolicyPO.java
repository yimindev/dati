package com.dati.permission.repository.po;

import com.dati.base.pojo.BasePO;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name = "row_policy",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_row_policy_table",
                columnNames = {"data_source_id", "schema_name", "table_name"}),
        indexes = @Index(name = "idx_row_policy_data_source", columnList = "data_source_id"))
public class RowPolicyPO extends BasePO {

    @Column(name = "data_source_id", length = 36, nullable = false)
    private String dataSourceId;

    @Column(name = "schema_name", length = 128, nullable = false)
    private String schemaName;

    @Column(name = "table_name", length = 128, nullable = false)
    private String tableName;

    @Column(length = 4000, nullable = false)
    private String predicate;

    @Column(nullable = false)
    private boolean enabled = true;

    @Column(length = 1024)
    private String description;
}
