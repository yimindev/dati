package com.dati.permission.server.pojo;

import com.dati.permission.domain.model.UserAttributeType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class CreateUserAttributeDefRequest {

    @NotBlank
    @Pattern(regexp = "^[a-z][a-z0-9_]{0,63}$")
    private String key;

    @NotBlank
    @Size(max = 64)
    private String displayName;

    @NotNull
    private UserAttributeType type;

    @Size(max = 1024)
    private String description;
}
