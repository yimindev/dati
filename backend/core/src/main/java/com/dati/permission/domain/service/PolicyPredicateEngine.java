package com.dati.permission.domain.service;

import com.dati.db.DbType;
import com.dati.permission.domain.model.UserAttributeState;
import com.dati.permission.domain.model.UserAttributeType;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Parses, validates and renders row policy predicates. Implementations may use a SQL
 * parser internally; parser types must not leak through this interface.
 */
public interface PolicyPredicateEngine {

    Validation validate(String predicateSql, Map<String, String> columnTypes,
                        Map<String, UserAttributeType> attributeTypes);

    String render(String predicateSql, Map<String, UserAttributeState> attributes,
                  Map<String, Object> systemVariables, DbType dbType);

    record Validation(Set<String> attributeKeys, List<String> warnings, boolean formRepresentable) {
    }
}
