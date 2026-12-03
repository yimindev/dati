package com.dati.permission.server.pojo;

import lombok.Data;

import java.util.List;

@Data
public class RowPolicySaveResponse {

    private final String id;

    private final List<String> warnings;
}
