package com.dati.permission.server.controller;

import com.dati.base.pojo.IdResponse;
import com.dati.permission.domain.model.RowPolicy;
import com.dati.permission.domain.model.RowPolicySaveResult;
import com.dati.permission.domain.service.RowPolicyService;
import com.dati.permission.server.assembler.RowPolicyAssembler;
import com.dati.permission.server.pojo.PreviewRowPolicyRequest;
import com.dati.permission.server.pojo.RowPolicyPreviewVO;
import com.dati.permission.server.pojo.RowPolicySaveResponse;
import com.dati.permission.server.pojo.RowPolicyVO;
import com.dati.permission.server.pojo.SaveRowPolicyRequest;
import com.dati.permission.server.pojo.SetRowPolicyEnabledRequest;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/v1/data-sources/{dataSourceId}/row-policies")
public class RowPolicyController {

    private final RowPolicyService rowPolicyService;
    private final RowPolicyAssembler assembler;

    public RowPolicyController(RowPolicyService rowPolicyService, RowPolicyAssembler assembler) {
        this.rowPolicyService = rowPolicyService;
        this.assembler = assembler;
    }

    @GetMapping
    public List<RowPolicyVO> list(@PathVariable String dataSourceId) {
        return assembler.toVOs(rowPolicyService.list(dataSourceId));
    }

    @PutMapping
    public RowPolicySaveResponse upsert(@PathVariable String dataSourceId,
                                        @Valid @RequestBody SaveRowPolicyRequest request) {
        RowPolicy policy = assembler.toModel(request);
        assembler.fillUpsertAudit(policy);
        RowPolicySaveResult result = rowPolicyService.upsert(dataSourceId, policy);
        return new RowPolicySaveResponse(result.id(), result.warnings());
    }

    @PatchMapping("/{policyId}")
    public IdResponse setEnabled(@PathVariable String dataSourceId,
                                 @PathVariable String policyId,
                                 @Valid @RequestBody SetRowPolicyEnabledRequest request) {
        rowPolicyService.setEnabled(dataSourceId, policyId, Boolean.TRUE.equals(request.getEnabled()));
        return new IdResponse(policyId);
    }

    @DeleteMapping("/{policyId}")
    public IdResponse delete(@PathVariable String dataSourceId, @PathVariable String policyId) {
        rowPolicyService.delete(dataSourceId, policyId);
        return new IdResponse(policyId);
    }

    @PostMapping("/preview")
    public RowPolicyPreviewVO preview(@PathVariable String dataSourceId,
                                      @Valid @RequestBody PreviewRowPolicyRequest request) {
        RowPolicy policy = assembler.toModel(request);
        return assembler.toVO(rowPolicyService.preview(dataSourceId, policy));
    }
}
