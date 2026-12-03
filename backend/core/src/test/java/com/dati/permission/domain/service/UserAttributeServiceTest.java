package com.dati.permission.domain.service;

import com.dati.auth.repository.po.UserPO;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.base.pojo.PageReq;
import com.dati.permission.domain.model.AuditAction;
import com.dati.permission.domain.model.AuditTargetType;
import com.dati.permission.domain.model.UserAttributeDef;
import com.dati.permission.domain.model.UserAttributeDefUsage;
import com.dati.permission.domain.model.UserAttributeState;
import com.dati.permission.domain.model.UserAttributeType;
import com.dati.permission.domain.model.UserAttributeUserSummary;
import com.dati.permission.repository.dao.RowPolicyAttributeRefDAO;
import com.dati.permission.repository.dao.UserAttributeDefDAO;
import com.dati.permission.repository.dao.UserAttributeUserDAO;
import com.dati.permission.repository.dao.UserAttributeValueDAO;
import com.dati.permission.repository.po.UserAttributeDefPO;
import com.dati.permission.repository.po.UserAttributeValuePO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("UserAttributeService unit tests")
class UserAttributeServiceTest {

    @Mock private UserAttributeDefDAO defDAO;
    @Mock private UserAttributeValueDAO valueDAO;
    @Mock private RowPolicyAttributeRefDAO attributeRefDAO;
    @Mock private UserAttributeUserDAO userDAO;
    @Mock private RowPermissionAuditService auditService;
    @Mock private PermissionService permissionService;

    private UserAttributeService service;

    @BeforeEach
    void setUp() {
        service = new UserAttributeService(defDAO, valueDAO, attributeRefDAO, userDAO, auditService, permissionService);
    }

    private static UserAttributeDefPO defPO(String id, String key, UserAttributeType type) {
        UserAttributeDefPO po = new UserAttributeDefPO();
        po.setId(id);
        po.setAttributeKey(key);
        po.setDisplayName(key.toUpperCase());
        po.setAttributeType(type);
        return po;
    }

    private static UserAttributeDef defModel(String key, UserAttributeType type) {
        UserAttributeDef def = new UserAttributeDef();
        def.setKey(key);
        def.setDisplayName(key.toUpperCase());
        def.setType(type);
        def.setCreatedBy("admin");
        def.setUpdatedBy("admin");
        return def;
    }

    private static UserAttributeValuePO valuePO(String userId, String attributeId, String text) {
        UserAttributeValuePO po = new UserAttributeValuePO();
        po.setId("v-1");
        po.setUserId(userId);
        po.setAttributeId(attributeId);
        po.setValueText(text);
        return po;
    }

    @Test
    @DisplayName("create rejects a key that does not match the attribute key pattern")
    void createRejectsInvalidKey() {
        assertThatThrownBy(() -> service.createDef(defModel("Org", UserAttributeType.STRING)))
                .isInstanceOf(DatiException.class)
                .extracting(e -> ((DatiException) e).getCode())
                .isEqualTo(ErrorCode.ATTRIBUTE_INVALID);

        verifyNoInteractions(defDAO);
    }

    @ParameterizedTest
    @ValueSource(strings = {"_hidden", "1org", "org-name", "org name", ""})
    @DisplayName("create rejects malformed keys")
    void createRejectsMalformedKeys(String key) {
        assertThatThrownBy(() -> service.createDef(defModel(key, UserAttributeType.STRING)))
                .isInstanceOf(DatiException.class)
                .extracting(e -> ((DatiException) e).getCode())
                .isEqualTo(ErrorCode.ATTRIBUTE_INVALID);
    }

    @Test
    @DisplayName("create rejects a duplicate key")
    void createRejectsDuplicateKey() {
        when(defDAO.existsByAttributeKey("org")).thenReturn(true);

        assertThatThrownBy(() -> service.createDef(defModel("org", UserAttributeType.STRING)))
                .isInstanceOf(DatiException.class)
                .extracting(e -> ((DatiException) e).getCode())
                .isEqualTo(ErrorCode.ATTRIBUTE_DUPLICATE);

        verify(defDAO, never()).save(any());
        verifyNoInteractions(auditService);
    }

    @Test
    @DisplayName("create saves the definition and audits it")
    void createSavesAndAudits() {
        when(defDAO.save(any())).thenAnswer(invocation -> {
            UserAttributeDefPO po = invocation.getArgument(0);
            po.setId("a-1");
            return po;
        });

        String id = service.createDef(defModel("org", UserAttributeType.STRING));

        assertThat(id).isEqualTo("a-1");
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> newValue =
                (ArgumentCaptor) ArgumentCaptor.forClass(Map.class);
        verify(auditService).record(eq(AuditTargetType.ATTRIBUTE_DEF), eq("a-1"), eq("org"),
                eq(AuditAction.CREATE), isNull(), newValue.capture());
        assertThat(newValue.getValue())
                .containsEntry("key", "org")
                .containsEntry("type", "STRING");
    }

    @Test
    @DisplayName("create requires a global administrator")
    void createRequiresAdmin() {
        doThrow(new DatiException(ErrorCode.PERMISSION_DENIED)).when(permissionService).requireAdmin();

        assertThatThrownBy(() -> service.createDef(defModel("org", UserAttributeType.STRING)))
                .isInstanceOf(DatiException.class)
                .extracting(e -> ((DatiException) e).getCode())
                .isEqualTo(ErrorCode.PERMISSION_DENIED);

        verifyNoInteractions(defDAO);
    }

    @Test
    @DisplayName("update keeps fields that were not submitted")
    void updateKeepsUnsubmittedFields() {
        UserAttributeDefPO po = defPO("a-1", "org", UserAttributeType.STRING);
        po.setDescription("original");
        when(defDAO.findById("a-1")).thenReturn(Optional.of(po));

        UserAttributeDef update = new UserAttributeDef();
        update.setDisplayName("Organization");
        update.setUpdatedBy("admin2");
        service.updateDef("a-1", update);

        assertThat(po.getDisplayName()).isEqualTo("Organization");
        assertThat(po.getDescription()).isEqualTo("original");
        assertThat(po.getUpdatedBy()).isEqualTo("admin2");
        verify(defDAO).save(po);
        verify(auditService).record(eq(AuditTargetType.ATTRIBUTE_DEF), eq("a-1"), eq("org"),
                eq(AuditAction.UPDATE), any(), any());
    }

    @Test
    @DisplayName("update writes no audit entry when nothing changed")
    void updateSkipsAuditWhenUnchanged() {
        UserAttributeDefPO po = defPO("a-1", "org", UserAttributeType.STRING);
        when(defDAO.findById("a-1")).thenReturn(Optional.of(po));

        UserAttributeDef update = new UserAttributeDef();
        update.setDisplayName("ORG");
        update.setUpdatedBy("admin2");
        service.updateDef("a-1", update);

        verifyNoInteractions(auditService);
    }

    @Test
    @DisplayName("update clears the description with an empty string")
    void updateClearsDescription() {
        UserAttributeDefPO po = defPO("a-1", "org", UserAttributeType.STRING);
        po.setDescription("original");
        when(defDAO.findById("a-1")).thenReturn(Optional.of(po));

        UserAttributeDef update = new UserAttributeDef();
        update.setDescription("");
        update.setUpdatedBy("admin2");
        service.updateDef("a-1", update);

        assertThat(po.getDescription()).isEmpty();
        verify(auditService).record(eq(AuditTargetType.ATTRIBUTE_DEF), eq("a-1"), eq("org"),
                eq(AuditAction.UPDATE), any(), any());
    }

    @Test
    @DisplayName("update rejects a blank display name")
    void updateRejectsBlankDisplayName() {
        when(defDAO.findById("a-1")).thenReturn(Optional.of(defPO("a-1", "org", UserAttributeType.STRING)));
        UserAttributeDef update = new UserAttributeDef();
        update.setDisplayName("  ");
        update.setUpdatedBy("admin2");

        assertThatThrownBy(() -> service.updateDef("a-1", update))
                .isInstanceOf(DatiException.class)
                .extracting(e -> ((DatiException) e).getCode())
                .isEqualTo(ErrorCode.ATTRIBUTE_INVALID);
    }

    @Test
    @DisplayName("update rejects an unknown attribute")
    void updateRejectsUnknownAttribute() {
        when(defDAO.findById("missing")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.updateDef("missing", new UserAttributeDef()))
                .isInstanceOf(DatiException.class)
                .extracting(e -> ((DatiException) e).getCode())
                .isEqualTo(ErrorCode.ATTRIBUTE_NOT_FOUND);
    }

    @Test
    @DisplayName("delete is blocked while a row policy references the attribute")
    void deleteBlockedWhenReferenced() {
        when(defDAO.findById("a-1")).thenReturn(Optional.of(defPO("a-1", "org", UserAttributeType.STRING)));
        when(attributeRefDAO.countByAttributeId("a-1")).thenReturn(2L);

        assertThatThrownBy(() -> service.deleteDef("a-1"))
                .isInstanceOf(DatiException.class)
                .hasMessageContaining("2")
                .extracting(e -> ((DatiException) e).getCode())
                .isEqualTo(ErrorCode.ATTRIBUTE_IN_USE);

        verify(valueDAO, never()).deleteByAttributeId(anyString());
        verify(auditService, never()).record(any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("delete removes values, the definition, and audits the old snapshot")
    void deleteRemovesValuesAndAudits() {
        UserAttributeDefPO po = defPO("a-1", "org", UserAttributeType.STRING);
        when(defDAO.findById("a-1")).thenReturn(Optional.of(po));
        when(attributeRefDAO.countByAttributeId("a-1")).thenReturn(0L);

        service.deleteDef("a-1");

        verify(valueDAO).deleteByAttributeId("a-1");
        verify(defDAO).delete(po);
        verify(auditService).record(eq(AuditTargetType.ATTRIBUTE_DEF), eq("a-1"), eq("org"),
                eq(AuditAction.DELETE), any(), isNull());
    }

    @Test
    @DisplayName("attribute usage counts are returned per definition")
    void listDefsReturnsUsageCounts() {
        when(defDAO.findAllByOrderByAttributeKeyAsc()).thenReturn(List.of(
                defPO("a-1", "org", UserAttributeType.STRING),
                defPO("a-2", "level", UserAttributeType.NUMBER)));
        when(attributeRefDAO.countGroupedByAttributeId())
                .thenReturn(Collections.singletonList(new Object[]{"a-1", 2L}));

        List<UserAttributeDefUsage> usages = service.listDefs();

        assertThat(usages).extracting(UserAttributeDefUsage::usageCount).containsExactly(2L, 0L);
    }

    @Test
    @DisplayName("attribute values are normalized per declared type")
    void setValuesNormalizesPerType() {
        when(userDAO.existsById("u-1")).thenReturn(true);
        when(defDAO.findAll()).thenReturn(List.of(
                defPO("a-1", "org", UserAttributeType.STRING),
                defPO("a-2", "level", UserAttributeType.NUMBER),
                defPO("a-3", "can_view_all", UserAttributeType.BOOLEAN)));
        when(valueDAO.findByUserIdAndAttributeId(eq("u-1"), anyString())).thenReturn(Optional.empty());

        Map<String, String> values = new LinkedHashMap<>();
        values.put("org", "  acme  ");
        values.put("level", "3.00");
        values.put("can_view_all", "TRUE");
        service.setUserAttributes("u-1", values);

        ArgumentCaptor<UserAttributeValuePO> saved = ArgumentCaptor.forClass(UserAttributeValuePO.class);
        verify(valueDAO, org.mockito.Mockito.times(3)).save(saved.capture());
        assertThat(saved.getAllValues()).extracting(UserAttributeValuePO::getValueText)
                .containsExactlyInAnyOrder("acme", "3", "true");
        verify(auditService, org.mockito.Mockito.times(3)).record(
                eq(AuditTargetType.ATTRIBUTE_VALUE), eq("u-1"), anyString(),
                eq(AuditAction.CREATE), isNull(), any());
    }

    @Test
    @DisplayName("blank input clears the stored value and is audited")
    void blankValueClearsStoredRow() {
        UserAttributeValuePO stored = valuePO("u-1", "a-1", "acme");
        when(userDAO.existsById("u-1")).thenReturn(true);
        when(defDAO.findAll()).thenReturn(List.of(defPO("a-1", "org", UserAttributeType.STRING)));
        when(valueDAO.findByUserIdAndAttributeId("u-1", "a-1")).thenReturn(Optional.of(stored));

        service.setUserAttributes("u-1", Map.of("org", "   "));

        verify(valueDAO).delete(stored);
        verify(valueDAO, never()).save(any());
        verify(auditService).record(eq(AuditTargetType.ATTRIBUTE_VALUE), eq("u-1"), eq("org"),
                eq(AuditAction.UPDATE), eq(Map.of("value", "acme")), isNull());
    }

    @Test
    @DisplayName("an unchanged value is neither written nor audited")
    void unchangedValueIsSkipped() {
        UserAttributeValuePO stored = valuePO("u-1", "a-1", "acme");
        when(userDAO.existsById("u-1")).thenReturn(true);
        when(defDAO.findAll()).thenReturn(List.of(defPO("a-1", "org", UserAttributeType.STRING)));
        when(valueDAO.findByUserIdAndAttributeId("u-1", "a-1")).thenReturn(Optional.of(stored));

        service.setUserAttributes("u-1", Map.of("org", "acme"));

        verify(valueDAO, never()).save(any());
        verify(valueDAO, never()).delete(any());
        verifyNoInteractions(auditService);
    }

    @Test
    @DisplayName("an unknown attribute key is rejected")
    void unknownAttributeKeyIsRejected() {
        when(userDAO.existsById("u-1")).thenReturn(true);
        when(defDAO.findAll()).thenReturn(List.of(defPO("a-1", "org", UserAttributeType.STRING)));

        assertThatThrownBy(() -> service.setUserAttributes("u-1", Map.of("dept", "sales")))
                .isInstanceOf(DatiException.class)
                .extracting(e -> ((DatiException) e).getCode())
                .isEqualTo(ErrorCode.ATTRIBUTE_INVALID);
    }

    @Test
    @DisplayName("an invalid number is rejected")
    void invalidNumberIsRejected() {
        when(userDAO.existsById("u-1")).thenReturn(true);
        when(defDAO.findAll()).thenReturn(List.of(defPO("a-1", "level", UserAttributeType.NUMBER)));

        assertThatThrownBy(() -> service.setUserAttributes("u-1", Map.of("level", "high")))
                .isInstanceOf(DatiException.class)
                .extracting(e -> ((DatiException) e).getCode())
                .isEqualTo(ErrorCode.ATTRIBUTE_INVALID);
    }

    @Test
    @DisplayName("an invalid boolean is rejected")
    void invalidBooleanIsRejected() {
        when(userDAO.existsById("u-1")).thenReturn(true);
        when(defDAO.findAll()).thenReturn(List.of(defPO("a-1", "flag", UserAttributeType.BOOLEAN)));

        assertThatThrownBy(() -> service.setUserAttributes("u-1", Map.of("flag", "yes")))
                .isInstanceOf(DatiException.class)
                .extracting(e -> ((DatiException) e).getCode())
                .isEqualTo(ErrorCode.ATTRIBUTE_INVALID);
    }

    @Test
    @DisplayName("a string value with control characters is rejected")
    void controlCharactersAreRejected() {
        when(userDAO.existsById("u-1")).thenReturn(true);
        when(defDAO.findAll()).thenReturn(List.of(defPO("a-1", "org", UserAttributeType.STRING)));

        assertThatThrownBy(() -> service.setUserAttributes("u-1", Map.of("org", "a" + (char) 0 + "b")))
                .isInstanceOf(DatiException.class)
                .extracting(e -> ((DatiException) e).getCode())
                .isEqualTo(ErrorCode.ATTRIBUTE_INVALID);
    }

    @Test
    @DisplayName("setting values for an unknown user is rejected")
    void unknownUserIsRejected() {
        when(userDAO.existsById("missing")).thenReturn(false);

        assertThatThrownBy(() -> service.setUserAttributes("missing", Map.of("org", "acme")))
                .isInstanceOf(DatiException.class)
                .extracting(e -> ((DatiException) e).getCode())
                .isEqualTo(ErrorCode.ATTRIBUTE_USER_NOT_FOUND);
    }

    @Test
    @DisplayName("user attributes mark unset definitions")
    void listUserAttributesMarksUnset() {
        when(userDAO.existsById("u-1")).thenReturn(true);
        when(defDAO.findAllByOrderByAttributeKeyAsc()).thenReturn(List.of(
                defPO("a-1", "level", UserAttributeType.NUMBER),
                defPO("a-2", "org", UserAttributeType.STRING)));
        when(valueDAO.findByUserId("u-1")).thenReturn(List.of(valuePO("u-1", "a-2", "acme")));

        List<UserAttributeState> states = service.listUserAttributes("u-1");

        assertThat(states).hasSize(2);
        assertThat(states.get(0).definition().getKey()).isEqualTo("level");
        assertThat(states.get(0).isSet()).isFalse();
        assertThat(states.get(1).definition().getKey()).isEqualTo("org");
        assertThat(states.get(1).isSet()).isTrue();
        assertThat(states.get(1).valueText()).isEqualTo("acme");
    }

    @Test
    @DisplayName("internal attribute resolution does not require an administrator")
    void resolveUserAttributesDoesNotRequireAdmin() {
        when(defDAO.findAllByOrderByAttributeKeyAsc()).thenReturn(List.of(
                defPO("a-1", "org", UserAttributeType.STRING)));
        when(valueDAO.findByUserId("u-1")).thenReturn(List.of(valuePO("u-1", "a-1", "acme")));

        List<UserAttributeState> states = service.resolveUserAttributes("u-1");

        assertThat(states).singleElement().satisfies(state -> {
            assertThat(state.definition().getKey()).isEqualTo("org");
            assertThat(state.valueText()).isEqualTo("acme");
        });
        verifyNoInteractions(permissionService);
    }

    @Test
    @DisplayName("user list filters by a missing attribute and reports set keys")
    void listUsersFiltersByMissingAttribute() {
        UserPO user = new UserPO();
        user.setId("u-1");
        user.setName("alice");
        user.setDisplayName("Alice");
        Page<UserPO> page = new PageImpl<>(List.of(user), PageRequest.of(0, 10), 1);
        when(defDAO.findByAttributeKey("org")).thenReturn(Optional.of(defPO("a-1", "org", UserAttributeType.STRING)));
        when(userDAO.searchByKeywordExcludingAttribute("", "a-1", PageRequest.of(0, 10))).thenReturn(page);
        when(defDAO.findAll()).thenReturn(List.of(defPO("a-1", "org", UserAttributeType.STRING)));
        when(valueDAO.findByUserIdIn(List.of("u-1"))).thenReturn(List.of(valuePO("u-1", "a-1", "acme")));

        Page<UserAttributeUserSummary> result = service.listUsers(new PageReq(), null, "org");

        assertThat(result.getTotalElements()).isEqualTo(1);
        assertThat(result.getContent().getFirst().setAttributeKeys()).isEqualTo(Set.of("org"));
        verify(userDAO, never()).searchByKeyword(anyString(), any());
    }

    @Test
    @DisplayName("user list without a filter searches all users")
    void listUsersWithoutFilter() {
        Page<UserPO> page = new PageImpl<>(List.of());
        when(userDAO.searchByKeyword("", PageRequest.of(0, 10))).thenReturn(page);

        Page<UserAttributeUserSummary> result = service.listUsers(new PageReq(), "  ", null);

        assertThat(result.getContent()).isEmpty();
        verify(userDAO).searchByKeyword("", PageRequest.of(0, 10));
    }
}
