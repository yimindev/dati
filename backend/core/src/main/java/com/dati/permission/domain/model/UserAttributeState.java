package com.dati.permission.domain.model;

/** One attribute definition together with the current user's value, if any. */
public record UserAttributeState(UserAttributeDef definition, String valueText) {

    public boolean isSet() {
        return valueText != null;
    }
}
