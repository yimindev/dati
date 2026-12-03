package com.dati.permission.server.pojo;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

@Data
public class SetRowPolicyEnabledRequest {

    @NotNull
    private Boolean enabled;
}
