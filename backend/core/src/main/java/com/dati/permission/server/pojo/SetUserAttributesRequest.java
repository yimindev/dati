package com.dati.permission.server.pojo;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.util.Map;

@Data
public class SetUserAttributesRequest {

    @NotNull
    private Map<String, String> values;
}
