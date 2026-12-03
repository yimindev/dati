package com.dati.permission.server.controller;

import com.dati.permission.domain.model.RowPolicyPreview;
import com.dati.permission.domain.model.RowPolicySaveResult;
import com.dati.permission.domain.model.RowPolicyStatus;
import com.dati.permission.domain.service.RowPolicyService;
import com.dati.permission.server.assembler.RowPolicyAssembler;
import com.dati.permission.server.pojo.RowPolicyPreviewVO;
import com.dati.permission.server.pojo.RowPolicyVO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(RowPolicyController.class)
@ActiveProfiles("test")
@AutoConfigureMockMvc(addFilters = false)
@DisplayName("RowPolicyController integration tests")
class RowPolicyControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private RowPolicyService rowPolicyService;

    @MockitoBean
    private RowPolicyAssembler assembler;

    @Test
    @DisplayName("List row policies")
    void listPolicies() throws Exception {
        RowPolicyVO vo = new RowPolicyVO();
        vo.setId("p1");
        vo.setSchema("sales");
        vo.setTable("orders");
        vo.setStatus(RowPolicyStatus.NORMAL);
        vo.setEnabled(true);
        vo.setPredicate("tenant_id = _attr.org");
        vo.setReferencedAttributes(List.of("org"));
        when(assembler.toVOs(any())).thenReturn(List.of(vo));

        mockMvc.perform(get("/v1/data-sources/ds-1/row-policies"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value("p1"))
                .andExpect(jsonPath("$[0].status").value("NORMAL"))
                .andExpect(jsonPath("$[0].referenced_attributes[0]").value("org"));
    }

    @Test
    @DisplayName("Upsert a row policy and return warnings")
    void upsertPolicy() throws Exception {
        when(rowPolicyService.upsert(eq("ds-1"), any()))
                .thenReturn(new RowPolicySaveResult("p1", List.of("attribute type mismatch")));

        mockMvc.perform(put("/v1/data-sources/ds-1/row-policies")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"schema":"sales","table":"orders",
                                 "predicate":"tenant_id = _attr.org","enabled":true}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("p1"))
                .andExpect(jsonPath("$.warnings[0]").value("attribute type mismatch"));

        verify(assembler).fillUpsertAudit(any());
    }

    @Test
    @DisplayName("Upsert rejects a blank predicate")
    void upsertRejectsBlankPredicate() throws Exception {
        mockMvc.perform(put("/v1/data-sources/ds-1/row-policies")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"schema":"sales","table":"orders","predicate":" "}
                                """))
                .andExpect(status().isBadRequest());

        verify(rowPolicyService, never()).upsert(any(), any());
    }

    @Test
    @DisplayName("Patch enables or disables a policy")
    void patchEnabled() throws Exception {
        doNothing().when(rowPolicyService).setEnabled("ds-1", "p1", false);

        mockMvc.perform(patch("/v1/data-sources/ds-1/row-policies/p1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"enabled":false}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("p1"));
    }

    @Test
    @DisplayName("Patch rejects a missing enabled flag")
    void patchRejectsMissingEnabled() throws Exception {
        mockMvc.perform(patch("/v1/data-sources/ds-1/row-policies/p1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest());

        verify(rowPolicyService, never()).setEnabled(any(), any(), anyBoolean());
    }

    @Test
    @DisplayName("Delete a policy")
    void deletePolicy() throws Exception {
        mockMvc.perform(delete("/v1/data-sources/ds-1/row-policies/p1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("p1"));
    }

    @Test
    @DisplayName("Preview a policy")
    void previewPolicy() throws Exception {
        RowPolicyPreviewVO vo = new RowPolicyPreviewVO();
        vo.setRenderedPredicate("tenant_id = 'acme'");
        vo.setAttributes(List.of());
        vo.setWarnings(List.of());
        vo.setFormRepresentable(true);
        when(rowPolicyService.preview(eq("ds-1"), any()))
                .thenReturn(new RowPolicyPreview("tenant_id = 'acme'", List.of(), List.of(), true));
        when(assembler.toVO(any(RowPolicyPreview.class))).thenReturn(vo);

        mockMvc.perform(post("/v1/data-sources/ds-1/row-policies/preview")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"schema":"sales","table":"orders","predicate":"tenant_id = _attr.org"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rendered_predicate").value("tenant_id = 'acme'"))
                .andExpect(jsonPath("$.form_representable").value(true));
    }
}
