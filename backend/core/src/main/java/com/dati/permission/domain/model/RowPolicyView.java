package com.dati.permission.domain.model;

import java.util.List;

/** One row policy together with its target status and the attribute keys it references. */
public record RowPolicyView(RowPolicy policy, RowPolicyStatus status, String tableId,
                            List<String> referencedAttributes) {
}
