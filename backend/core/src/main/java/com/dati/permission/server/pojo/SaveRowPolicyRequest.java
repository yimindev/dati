package com.dati.permission.server.pojo;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class SaveRowPolicyRequest {

    @Size(max = 128)
    private String schema;

    @NotBlank
    @Size(max = 128)
    private String table;

    @NotBlank
    @Size(max = 4000)
    private String predicate;

    private Boolean enabled = true;

    @Size(max = 1024)
    private String description;
}
