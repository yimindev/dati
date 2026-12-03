package com.dati.permission.server.controller;

import com.dati.permission.domain.model.UserAttributeType;
import com.dati.permission.domain.service.UserAttributeService;
import com.dati.permission.server.assembler.UserAttributeAssembler;
import com.dati.permission.server.pojo.UserAttributeDefVO;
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
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(UserAttributeDefController.class)
@ActiveProfiles("test")
@AutoConfigureMockMvc(addFilters = false)
@DisplayName("UserAttributeDefController integration tests")
class UserAttributeDefControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private UserAttributeService userAttributeService;

    @MockitoBean
    private UserAttributeAssembler assembler;

    @Test
    @DisplayName("List attribute definitions")
    void listDefsReturnsUsageCount() throws Exception {
        UserAttributeDefVO vo = new UserAttributeDefVO();
        vo.setId("a-1");
        vo.setKey("org");
        vo.setDisplayName("Organization");
        vo.setType(UserAttributeType.STRING);
        vo.setUsageCount(2);
        when(assembler.toDefVOs(any())).thenReturn(List.of(vo));

        mockMvc.perform(get("/v1/user-attribute-defs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].key").value("org"))
                .andExpect(jsonPath("$[0].display_name").value("Organization"))
                .andExpect(jsonPath("$[0].usage_count").value(2));
    }

    @Test
    @DisplayName("Create an attribute definition")
    void createDefReturnsId() throws Exception {
        when(userAttributeService.createDef(any())).thenReturn("a-1");

        mockMvc.perform(post("/v1/user-attribute-defs")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"key":"org","display_name":"Organization","type":"STRING","description":"tenant"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("a-1"));
    }

    @Test
    @DisplayName("Create rejects a malformed key")
    void createDefRejectsMalformedKey() throws Exception {
        mockMvc.perform(post("/v1/user-attribute-defs")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"key":"Org","display_name":"Organization","type":"STRING"}
                                """))
                .andExpect(status().isBadRequest());

        verify(userAttributeService, never()).createDef(any());
    }

    @Test
    @DisplayName("Create rejects an unknown type")
    void createDefRejectsUnknownType() throws Exception {
        mockMvc.perform(post("/v1/user-attribute-defs")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"key":"org","display_name":"Organization","type":"LIST"}
                                """))
                .andExpect(status().isBadRequest());

        verify(userAttributeService, never()).createDef(any());
    }

    @Test
    @DisplayName("Update an attribute definition")
    void updateDefReturnsId() throws Exception {
        doNothing().when(userAttributeService).updateDef(eq("a-1"), any());

        mockMvc.perform(put("/v1/user-attribute-defs/a-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"display_name":"Tenant","description":""}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("a-1"));
    }

    @Test
    @DisplayName("Delete an attribute definition")
    void deleteDefReturnsId() throws Exception {
        doNothing().when(userAttributeService).deleteDef("a-1");

        mockMvc.perform(delete("/v1/user-attribute-defs/a-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("a-1"));
    }
}
