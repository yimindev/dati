package com.dati.permission.server.pojo;

import lombok.Data;

import java.util.List;

@Data
public class RowPolicyPreviewVO {

    private String renderedPredicate;

    private List<RowPolicyPreviewAttributeVO> attributes;

    private List<String> warnings;

    private boolean formRepresentable;
}
