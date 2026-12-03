package com.dati.permission.domain.model;

import java.util.List;

/** Result of saving a row policy: the persisted id plus advisory validation warnings. */
public record RowPolicySaveResult(String id, List<String> warnings) {
}
