package com.dati.permission.domain.model;

import java.util.Set;

/** User row in the attribute management list, with the attribute keys that currently have a value. */
public record UserAttributeUserSummary(String id, String name, String displayName, Set<String> setAttributeKeys) {
}
