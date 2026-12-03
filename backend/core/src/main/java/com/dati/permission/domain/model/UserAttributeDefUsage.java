package com.dati.permission.domain.model;

/** Attribute definition with the number of row policies referencing it. */
public record UserAttributeDefUsage(UserAttributeDef definition, long usageCount) {
}
