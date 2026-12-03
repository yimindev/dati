package com.dati.permission.server.assembler;

import com.dati.auth.authentication.User;
import com.dati.base.RequestContext;
import com.dati.permission.domain.model.RowPolicy;
import com.dati.permission.domain.model.RowPolicyPreview;
import com.dati.permission.domain.model.RowPolicyView;
import com.dati.permission.server.pojo.PreviewRowPolicyRequest;
import com.dati.permission.server.pojo.RowPolicyPreviewAttributeVO;
import com.dati.permission.server.pojo.RowPolicyPreviewVO;
import com.dati.permission.server.pojo.RowPolicyVO;
import com.dati.permission.server.pojo.SaveRowPolicyRequest;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class RowPolicyAssembler {

    public RowPolicy toModel(SaveRowPolicyRequest request) {
        RowPolicy policy = new RowPolicy();
        policy.setSchema(request.getSchema());
        policy.setTableName(request.getTable());
        policy.setPredicate(request.getPredicate());
        policy.setEnabled(request.getEnabled() == null || request.getEnabled());
        policy.setDescription(request.getDescription());
        return policy;
    }

    public RowPolicy toModel(PreviewRowPolicyRequest request) {
        RowPolicy policy = new RowPolicy();
        policy.setSchema(request.getSchema());
        policy.setTableName(request.getTable());
        policy.setPredicate(request.getPredicate());
        return policy;
    }

    public void fillUpsertAudit(RowPolicy policy) {
        User user = RequestContext.getUser();
        if (user != null) {
            policy.setCreatedBy(user.getId());
            policy.setUpdatedBy(user.getId());
        }
    }

    public List<RowPolicyVO> toVOs(List<RowPolicyView> views) {
        return views.stream().map(this::toVO).toList();
    }

    public RowPolicyVO toVO(RowPolicyView view) {
        RowPolicy policy = view.policy();
        RowPolicyVO vo = new RowPolicyVO();
        vo.setId(policy.getId());
        vo.setSchema(policy.getSchema());
        vo.setTable(policy.getTableName());
        vo.setTableId(view.tableId());
        vo.setStatus(view.status());
        vo.setEnabled(policy.isEnabled());
        vo.setPredicate(policy.getPredicate());
        vo.setDescription(policy.getDescription());
        vo.setReferencedAttributes(view.referencedAttributes());
        vo.setCreatedAt(policy.getCreatedAt());
        vo.setUpdatedAt(policy.getUpdatedAt());
        return vo;
    }

    public RowPolicyPreviewVO toVO(RowPolicyPreview preview) {
        RowPolicyPreviewVO vo = new RowPolicyPreviewVO();
        vo.setRenderedPredicate(preview.renderedPredicate());
        vo.setAttributes(preview.attributes().stream().map(this::toVO).toList());
        vo.setWarnings(preview.warnings());
        vo.setFormRepresentable(preview.formRepresentable());
        return vo;
    }

    private RowPolicyPreviewAttributeVO toVO(RowPolicyPreview.AttributePreview attribute) {
        RowPolicyPreviewAttributeVO vo = new RowPolicyPreviewAttributeVO();
        vo.setKey(attribute.key());
        vo.setDisplayName(attribute.displayName());
        vo.setType(attribute.type());
        vo.setValue(attribute.value());
        vo.setSet(attribute.set());
        return vo;
    }
}
