package com.dati.permission.server.pojo;

import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class UpdateUserAttributeDefRequest {

    @Size(max = 64)
    private String displayName;

    @Size(max = 1024)
    private String description;
}
