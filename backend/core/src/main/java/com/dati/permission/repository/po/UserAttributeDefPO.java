package com.dati.permission.repository.po;

import com.dati.base.pojo.BasePO;
import com.dati.permission.domain.model.UserAttributeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name = "user_attribute_def", uniqueConstraints = @UniqueConstraint(
        name = "uk_user_attribute_def_key", columnNames = "attribute_key"))
public class UserAttributeDefPO extends BasePO {

    @Column(name = "attribute_key", length = 64, nullable = false)
    private String attributeKey;

    @Column(name = "display_name", length = 64, nullable = false)
    private String displayName;

    @Enumerated(EnumType.STRING)
    @Column(name = "attribute_type", length = 16, nullable = false)
    private UserAttributeType attributeType;

    @Column(length = 1024)
    private String description;
}
