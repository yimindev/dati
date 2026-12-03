package com.dati.permission.domain.model;

import java.util.List;

/** Rendered preview of a row policy for the current principal. */
public record RowPolicyPreview(String renderedPredicate, List<AttributePreview> attributes,
                               List<String> warnings, boolean formRepresentable) {

    public record AttributePreview(String key, String displayName, UserAttributeType type,
                                   String value, boolean set) {
    }
}
