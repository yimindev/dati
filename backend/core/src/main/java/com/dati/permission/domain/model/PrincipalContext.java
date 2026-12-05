package com.dati.permission.domain.model;

import java.util.Map;

/** Identity and row-scope attributes resolved for one request. */
public record PrincipalContext(String userId, String name, String displayName,
                               Map<String, UserAttributeState> attributes,
                               boolean admin) {
}
