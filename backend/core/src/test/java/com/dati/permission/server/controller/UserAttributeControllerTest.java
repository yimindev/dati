package com.dati.permission.server.controller;

import com.dati.base.pojo.PageResponse;
import com.dati.permission.domain.model.UserAttributeType;
import com.dati.permission.domain.service.UserAttributeService;
import com.dati.permission.server.assembler.UserAttributeAssembler;
import com.dati.permission.server.pojo.UserAttributeSettingVO;
import com.dati.permission.server.pojo.UserAttributeUserVO;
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
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(UserAttributeController.class)
@ActiveProfiles("test")
@AutoConfigureMockMvc(addFilters = false)
@DisplayName("UserAttributeController integration tests")
class UserAttributeControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private UserAttributeService userAttributeService;

    @MockitoBean
    private UserAttributeAssembler assembler;

    @Test
    @DisplayName("List users with attribute coverage")
    void listUsersReturnsCoverage() throws Exception {
        PageResponse<UserAttributeUserVO> response = new PageResponse<>();
        UserAttributeUserVO vo = new UserAttributeUserVO();
        vo.setId("u-1");
        vo.setName("alice");
        vo.setDisplayName("Alice");
        vo.setSetAttributeKeys(java.util.Set.of("org"));
        response.setData(List.of(vo));
        response.setTotal(1);
        when(assembler.toUserPage(any())).thenReturn(response);

        mockMvc.perform(get("/v1/users")
                        .param("missing_attribute", "org")
                        .param("keyword", "ali"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].name").value("alice"))
                .andExpect(jsonPath("$.data[0].set_attribute_keys[0]").value("org"));

        verify(userAttributeService).listUsers(any(), eq("ali"), eq("org"));
    }

    @Test
    @DisplayName("List one user's attribute settings")
    void listUserAttributesReturnsDefinitionsAndValues() throws Exception {
        UserAttributeSettingVO org = new UserAttributeSettingVO();
        org.setKey("org");
        org.setDisplayName("Organization");
        org.setType(UserAttributeType.STRING);
        org.setValue("acme");
        org.setSet(true);
        UserAttributeSettingVO level = new UserAttributeSettingVO();
        level.setKey("level");
        level.setDisplayName("Level");
        level.setType(UserAttributeType.NUMBER);
        level.setSet(false);
        when(assembler.toSettingVOs(any())).thenReturn(List.of(org, level));

        mockMvc.perform(get("/v1/users/u-1/attributes"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].key").value("org"))
                .andExpect(jsonPath("$[0].value").value("acme"))
                .andExpect(jsonPath("$[0].set").value(true))
                .andExpect(jsonPath("$[1].set").value(false));
    }

    @Test
    @DisplayName("Set one user's attribute values")
    void setUserAttributesReturnsUserId() throws Exception {
        mockMvc.perform(put("/v1/users/u-1/attributes")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"values":{"org":"acme","level":"3","can_view_all":null}}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("u-1"));

        verify(userAttributeService).setUserAttributes(eq("u-1"), org.mockito.ArgumentMatchers.argThat(values ->
                "acme".equals(values.get("org"))
                        && "3".equals(values.get("level"))
                        && values.containsKey("can_view_all")
                        && values.get("can_view_all") == null));
    }

    @Test
    @DisplayName("Set rejects a request without values")
    void setRejectsMissingValues() throws Exception {
        mockMvc.perform(put("/v1/users/u-1/attributes")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest());

        verify(userAttributeService, org.mockito.Mockito.never()).setUserAttributes(any(), any());
    }
}
