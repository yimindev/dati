package com.dati.db.rewrite;

import java.util.Locale;
import java.util.Objects;

/**
 * Case-insensitive identity of a table within one data source.
 * The schema is always resolved by the caller; {@code name} is the physical table name.
 */
public record TableKey(String schema, String name) {

    public TableKey {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("table name is required");
        }
    }

    public String qualifiedName() {
        return schema == null ? name : schema + "." + name;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof TableKey key)) {
            return false;
        }
        return Objects.equals(lower(schema), lower(key.schema))
                && lower(name).equals(lower(key.name));
    }

    @Override
    public int hashCode() {
        return Objects.hash(lower(schema), lower(name));
    }

    private static String lower(String value) {
        return value == null ? null : value.toLowerCase(Locale.ROOT);
    }
}
