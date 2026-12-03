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
@Table(name = "user_attribute_value",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_user_attribute_value", columnNames = {"user_id", "attribute_id"}),
        indexes = @Index(name = "idx_user_attribute_value_attribute", columnList = "attribute_id"))
public class UserAttributeValuePO extends BasePO {

    @Column(name = "user_id", length = 64, nullable = false)
    private String userId;

    @Column(name = "attribute_id", length = 36, nullable = false)
    private String attributeId;

    @Column(name = "value_text", length = 1024)
    private String valueText;
}
