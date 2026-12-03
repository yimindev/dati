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
@Table(name = "row_policy_attribute_ref",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_row_policy_attribute_ref", columnNames = {"policy_id", "attribute_id"}),
        indexes = @Index(name = "idx_row_policy_attribute_ref_attribute", columnList = "attribute_id"))
public class RowPolicyAttributeRefPO extends BasePO {

    @Column(name = "policy_id", length = 36, nullable = false)
    private String policyId;

    @Column(name = "attribute_id", length = 36, nullable = false)
    private String attributeId;
}
