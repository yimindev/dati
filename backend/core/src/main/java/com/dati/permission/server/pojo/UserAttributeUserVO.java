package com.dati.permission.server.pojo;

import lombok.Data;

import java.util.LinkedHashSet;
import java.util.Set;

@Data
public class UserAttributeUserVO {

    private String id;

    private String name;

    private String displayName;

    private Set<String> setAttributeKeys = new LinkedHashSet<>();
}
