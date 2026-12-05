package com.dati.permission.domain.service;

import com.dati.auth.authentication.User;
import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.datasource.repository.dao.ColumnInfoDAO;
import com.dati.datasource.repository.dao.DataSourceDAO;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.datasource.repository.po.ColumnInfoPO;
import com.dati.datasource.repository.po.DataSourcePO;
import com.dati.datasource.repository.po.TableInfoPO;
import com.dati.db.DbType;
import com.dati.db.rewrite.jsqlparser.JsqlParserPolicyPredicateEngine;
import com.dati.permission.domain.model.AuditAction;
import com.dati.permission.domain.model.AuditTargetType;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.model.RowPolicy;
import com.dati.permission.domain.model.RowPolicyPreview;
import com.dati.permission.domain.model.RowPolicySaveResult;
import com.dati.permission.domain.model.RowPolicyStatus;
import com.dati.permission.domain.model.RowPolicyView;
import com.dati.permission.domain.model.UserAttributeDef;
import com.dati.permission.domain.model.UserAttributeState;
import com.dati.permission.domain.model.UserAttributeType;
import com.dati.permission.repository.dao.RowPolicyAttributeRefDAO;
import com.dati.permission.repository.dao.RowPolicyDAO;
import com.dati.permission.repository.dao.UserAttributeDefDAO;
import com.dati.permission.repository.po.RowPolicyAttributeRefPO;
import com.dati.permission.repository.po.RowPolicyPO;
import com.dati.permission.repository.po.UserAttributeDefPO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("RowPolicyService unit tests")
class RowPolicyServiceTest {

    @Mock private RowPolicyDAO policyDAO;
    @Mock private RowPolicyAttributeRefDAO attributeRefDAO;
    @Mock private TableInfoDAO tableInfoDAO;
    @Mock private ColumnInfoDAO columnInfoDAO;
    @Mock private DataSourceDAO dataSourceDAO;
    @Mock private UserAttributeDefDAO attributeDefDAO;
    @Mock private UserAttributeService userAttributeService;
    @Mock private RowPermissionAuditService auditService;
    @Mock private PermissionService permissionService;

    private RowPolicyService service;

    @BeforeEach
    void setUp() {
        service = new RowPolicyService(policyDAO, attributeRefDAO, tableInfoDAO, columnInfoDAO,
                dataSourceDAO, attributeDefDAO, userAttributeService, auditService, permissionService,
                new JsqlParserPolicyPredicateEngine());
        User user = new User();
        user.setId("u-1");
        user.setName("alice");
        RequestContext.setUser(user);
    }

    @AfterEach
    void tearDown() {
        RequestContext.clear();
    }

    @Test
    @DisplayName("lists normal and unmanaged policies")
    void listsNormalAndUnmanagedPolicies() {
        when(policyDAO.findByDataSourceIdOrderBySchemaNameAscTableNameAsc("ds-1"))
                .thenReturn(List.of(
                        policy("p1", "sales", "orders", "tenant_id = _attr.org", true),
                        policy("p2", "sales", "old_orders", "tenant_id = _attr.org", true)));
        when(dataSourceDAO.findById("ds-1")).thenReturn(Optional.of(dataSource(DbType.MYSQL, "sales")));
        when(tableInfoDAO.findByDataSourceId("ds-1"))
                .thenReturn(List.of(table("t1", "sales", "orders")));
        UserAttributeDefPO org = attributeDef("a1", "org", UserAttributeType.STRING);
        when(attributeDefDAO.findAll()).thenReturn(List.of(org));
        when(attributeRefDAO.findByPolicyIdIn(List.of("p1", "p2")))
                .thenReturn(List.of(reference("p1", "a1")));

        List<RowPolicyView> views = service.list("ds-1");

        assertThat(views).hasSize(2);
        assertThat(views.get(0).status()).isEqualTo(RowPolicyStatus.NORMAL);
        assertThat(views.get(0).tableId()).isEqualTo("t1");
        assertThat(views.get(0).referencedAttributes()).containsExactly("org");
        assertThat(views.get(1).status()).isEqualTo(RowPolicyStatus.UNMANAGED);
        assertThat(views.get(1).tableId()).isNull();
        assertThat(views.get(1).referencedAttributes()).isEmpty();
        verify(permissionService).requireDataSource("ds-1", Permission.VIEW);
    }

    @Test
    @DisplayName("runtime lookup returns only enabled policies without a permission check")
    void findEnabledReturnsOnlyEnabledPolicies() {
        when(policyDAO.findByDataSourceIdAndEnabledTrue("ds-1"))
                .thenReturn(List.of(policy("p1", "sales", "orders", "1 = 1", true)));

        assertThat(service.findEnabled("ds-1")).hasSize(1);
        verifyNoInteractions(permissionService);
    }

    @Test
    @DisplayName("metadata lookup reports only enabled policies")
    void hasEnabledPolicyChecksThePolicyFlag() {
        when(policyDAO.findFirstByDataSourceIdAndSchemaNameIgnoreCaseAndTableNameIgnoreCase(
                "ds-1", "sales", "orders"))
                .thenReturn(Optional.of(policy("p1", "sales", "orders", "1 = 1", true)));
        assertThat(service.hasEnabledPolicy("ds-1", "sales", "orders")).isTrue();

        when(policyDAO.findFirstByDataSourceIdAndSchemaNameIgnoreCaseAndTableNameIgnoreCase(
                "ds-1", "sales", "disabled"))
                .thenReturn(Optional.of(policy("p2", "sales", "disabled", "1 = 1", false)));
        assertThat(service.hasEnabledPolicy("ds-1", "sales", "disabled")).isFalse();

        assertThat(service.hasEnabledPolicy("ds-1", null, "orders")).isFalse();
        verifyNoInteractions(permissionService);
    }

    @Test
    @DisplayName("list requires VIEW permission")
    void listRequiresView() {
        doThrow(new DatiException(ErrorCode.PERMISSION_DENIED))
                .when(permissionService).requireDataSource("ds-1", Permission.VIEW);

        assertThatThrownBy(() -> service.list("ds-1"))
                .isInstanceOf(DatiException.class)
                .satisfies(error -> assertThat(((DatiException) error).getCode())
                        .isEqualTo(ErrorCode.PERMISSION_DENIED));

        verifyNoInteractions(policyDAO);
    }

    @Test
    @DisplayName("upsert creates a policy, references and audit entry")
    void upsertCreatesPolicy() {
        stubTarget("sales", "orders", List.of(column("tenant_id", "VARCHAR")),
                attributeDef("a1", "org", UserAttributeType.STRING));
        when(policyDAO.findFirstByDataSourceIdAndSchemaNameIgnoreCaseAndTableNameIgnoreCase(
                "ds-1", "sales", "orders")).thenReturn(Optional.empty());
        when(policyDAO.save(any())).thenAnswer(invocation -> {
            RowPolicyPO saved = invocation.getArgument(0);
            saved.setId("p1");
            return saved;
        });

        RowPolicySaveResult result = service.upsert("ds-1", draft("tenant_id = _attr.org"));

        assertThat(result.id()).isEqualTo("p1");
        assertThat(result.warnings()).isEmpty();
        ArgumentCaptor<RowPolicyPO> policyCaptor = ArgumentCaptor.forClass(RowPolicyPO.class);
        verify(policyDAO).save(policyCaptor.capture());
        assertThat(policyCaptor.getValue().getDataSourceId()).isEqualTo("ds-1");
        assertThat(policyCaptor.getValue().getSchemaName()).isEqualTo("sales");
        assertThat(policyCaptor.getValue().getTableName()).isEqualTo("orders");
        assertThat(policyCaptor.getValue().getPredicate()).isEqualTo("tenant_id = _attr.org");
        assertThat(policyCaptor.getValue().isEnabled()).isTrue();
        assertThat(policyCaptor.getValue().getCreatedBy()).isEqualTo("u-1");
        assertThat(policyCaptor.getValue().getUpdatedBy()).isEqualTo("u-1");

        verify(attributeRefDAO).deleteByPolicyId("p1");
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<RowPolicyAttributeRefPO>> refsCaptor =
                (ArgumentCaptor) ArgumentCaptor.forClass(List.class);
        verify(attributeRefDAO).saveAll(refsCaptor.capture());
        assertThat(refsCaptor.getValue()).singleElement().satisfies(ref -> {
            assertThat(ref.getPolicyId()).isEqualTo("p1");
            assertThat(ref.getAttributeId()).isEqualTo("a1");
        });
        verify(auditService).record(eq(AuditTargetType.ROW_POLICY), eq("p1"), eq("sales.orders"),
                eq(AuditAction.CREATE), isNull(), any());
        verify(permissionService).requireDataSource("ds-1", Permission.EDIT);
    }

    @Test
    @DisplayName("upsert resolves the data source default schema")
    void upsertUsesDefaultSchema() {
        lenient().when(dataSourceDAO.findById("ds-1"))
                .thenReturn(Optional.of(dataSource(DbType.MYSQL, "public")));
        when(tableInfoDAO.findFirstByDataSourceIdAndSchemaAndNameIgnoreCase("ds-1", "public", "orders"))
                .thenReturn(Optional.of(table("t1", "public", "orders")));
        when(columnInfoDAO.findByTableId("t1")).thenReturn(List.of());
        when(attributeDefDAO.findAll()).thenReturn(List.of());
        when(policyDAO.findFirstByDataSourceIdAndSchemaNameIgnoreCaseAndTableNameIgnoreCase(
                "ds-1", "public", "orders")).thenReturn(Optional.empty());
        when(policyDAO.save(any())).thenAnswer(invocation -> {
            RowPolicyPO saved = invocation.getArgument(0);
            saved.setId("p1");
            return saved;
        });
        RowPolicy draft = draft("1 = 1");
        draft.setSchema(null);

        service.upsert("ds-1", draft);

        ArgumentCaptor<RowPolicyPO> captor = ArgumentCaptor.forClass(RowPolicyPO.class);
        verify(policyDAO).save(captor.capture());
        assertThat(captor.getValue().getSchemaName()).isEqualTo("public");
    }

    @Test
    @DisplayName("upsert rejects an unknown table")
    void upsertRejectsUnknownTable() {
        when(dataSourceDAO.findById("ds-1")).thenReturn(Optional.of(dataSource(DbType.MYSQL, "sales")));
        when(tableInfoDAO.findFirstByDataSourceIdAndSchemaAndNameIgnoreCase("ds-1", "sales", "orders"))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.upsert("ds-1", draft("1 = 1")))
                .isInstanceOf(DatiException.class)
                .satisfies(error -> assertThat(((DatiException) error).getCode())
                        .isEqualTo(ErrorCode.ROW_POLICY_TABLE_INVALID));

        verify(policyDAO, never()).save(any());
    }

    @Test
    @DisplayName("upsert rejects an unsupported dialect")
    void upsertRejectsUnsupportedDialect() {
        when(dataSourceDAO.findById("ds-1"))
                .thenReturn(Optional.of(dataSource(DbType.CLICKHOUSE, "default")));

        assertThatThrownBy(() -> service.upsert("ds-1", draft("1 = 1")))
                .isInstanceOf(DatiException.class)
                .satisfies(error -> assertThat(((DatiException) error).getCode())
                        .isEqualTo(ErrorCode.ROW_POLICY_UNSUPPORTED_DIALECT));

        verifyNoInteractions(tableInfoDAO);
        verify(policyDAO, never()).save(any());
    }

    @Test
    @DisplayName("upsert rejects an unresolved schema")
    void upsertRejectsUnresolvedSchema() {
        when(dataSourceDAO.findById("ds-1")).thenReturn(Optional.of(dataSource(DbType.MYSQL, null)));
        RowPolicy draft = draft("1 = 1");
        draft.setSchema(null);

        assertThatThrownBy(() -> service.upsert("ds-1", draft))
                .isInstanceOf(DatiException.class)
                .satisfies(error -> assertThat(((DatiException) error).getCode())
                        .isEqualTo(ErrorCode.ROW_POLICY_INVALID));
    }

    @Test
    @DisplayName("upsert rejects an invalid predicate")
    void upsertRejectsInvalidPredicate() {
        stubTarget("sales", "orders", List.of(column("tenant_id", "VARCHAR")),
                attributeDef("a1", "org", UserAttributeType.STRING));

        assertThatThrownBy(() -> service.upsert("ds-1", draft("missing = 'x'")))
                .isInstanceOf(DatiException.class)
                .satisfies(error -> assertThat(((DatiException) error).getCode())
                        .isEqualTo(ErrorCode.ROW_POLICY_INVALID));

        verify(policyDAO, never()).save(any());
    }

    @Test
    @DisplayName("upsert updates an existing policy and audits the change")
    void upsertUpdatesExistingPolicy() {
        stubTarget("sales", "orders", List.of(column("tenant_id", "VARCHAR")),
                attributeDef("a1", "org", UserAttributeType.STRING));
        RowPolicyPO existing = policy("p1", "sales", "orders", "tenant_id = 'old'", false);
        when(policyDAO.findFirstByDataSourceIdAndSchemaNameIgnoreCaseAndTableNameIgnoreCase(
                "ds-1", "sales", "orders")).thenReturn(Optional.of(existing));
        when(policyDAO.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        RowPolicySaveResult result = service.upsert("ds-1", draft("tenant_id = _attr.org"));

        assertThat(result.id()).isEqualTo("p1");
        assertThat(existing.getPredicate()).isEqualTo("tenant_id = _attr.org");
        assertThat(existing.isEnabled()).isTrue();
        verify(attributeRefDAO).deleteByPolicyId("p1");
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> oldValue =
                (ArgumentCaptor) ArgumentCaptor.forClass(Map.class);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> newValue =
                (ArgumentCaptor) ArgumentCaptor.forClass(Map.class);
        verify(auditService).record(eq(AuditTargetType.ROW_POLICY), eq("p1"), eq("sales.orders"),
                eq(AuditAction.UPDATE), oldValue.capture(), newValue.capture());
        assertThat(oldValue.getValue()).containsEntry("predicate", "tenant_id = 'old'");
        assertThat(newValue.getValue()).containsEntry("predicate", "tenant_id = _attr.org");
    }

    @Test
    @DisplayName("upsert returns type-mismatch warnings without blocking")
    void upsertReturnsWarnings() {
        stubTarget("sales", "orders", List.of(column("tenant_id", "BIGINT")),
                attributeDef("a1", "org", UserAttributeType.STRING));
        when(policyDAO.findFirstByDataSourceIdAndSchemaNameIgnoreCaseAndTableNameIgnoreCase(
                "ds-1", "sales", "orders")).thenReturn(Optional.empty());
        when(policyDAO.save(any())).thenAnswer(invocation -> {
            RowPolicyPO saved = invocation.getArgument(0);
            saved.setId("p1");
            return saved;
        });

        RowPolicySaveResult result = service.upsert("ds-1", draft("tenant_id = _attr.org"));

        assertThat(result.warnings()).anyMatch(warning -> warning.contains("BIGINT"));
    }

    @Test
    @DisplayName("setEnabled toggles and audits")
    void setEnabledTogglesAndAudits() {
        RowPolicyPO existing = policy("p1", "sales", "orders", "1 = 1", true);
        when(policyDAO.findByDataSourceIdAndId("ds-1", "p1")).thenReturn(Optional.of(existing));

        service.setEnabled("ds-1", "p1", false);

        assertThat(existing.isEnabled()).isFalse();
        assertThat(existing.getUpdatedBy()).isEqualTo("u-1");
        verify(policyDAO).save(existing);
        verify(auditService).record(eq(AuditTargetType.ROW_POLICY), eq("p1"), eq("sales.orders"),
                eq(AuditAction.DISABLE), eq(Map.of("enabled", true)), eq(Map.of("enabled", false)));
    }

    @Test
    @DisplayName("setEnabled is a no-op when the value is unchanged")
    void setEnabledNoOpWhenUnchanged() {
        RowPolicyPO existing = policy("p1", "sales", "orders", "1 = 1", true);
        when(policyDAO.findByDataSourceIdAndId("ds-1", "p1")).thenReturn(Optional.of(existing));

        service.setEnabled("ds-1", "p1", true);

        verify(policyDAO, never()).save(any());
        verifyNoInteractions(auditService);
    }

    @Test
    @DisplayName("setEnabled rejects a policy from another data source")
    void setEnabledRejectsUnknownPolicy() {
        when(policyDAO.findByDataSourceIdAndId("ds-1", "p1")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.setEnabled("ds-1", "p1", false))
                .isInstanceOf(DatiException.class)
                .satisfies(error -> assertThat(((DatiException) error).getCode())
                        .isEqualTo(ErrorCode.ROW_POLICY_NOT_FOUND));
    }

    @Test
    @DisplayName("delete removes references, policy and audits")
    void deletesPolicy() {
        RowPolicyPO existing = policy("p1", "sales", "orders", "1 = 1", true);
        when(policyDAO.findByDataSourceIdAndId("ds-1", "p1")).thenReturn(Optional.of(existing));

        service.delete("ds-1", "p1");

        verify(attributeRefDAO).deleteByPolicyId("p1");
        verify(policyDAO).delete(existing);
        verify(auditService).record(eq(AuditTargetType.ROW_POLICY), eq("p1"), eq("sales.orders"),
                eq(AuditAction.DELETE), any(), isNull());
    }

    @Test
    @DisplayName("preview renders the current user's attributes")
    void previewRendersCurrentUserAttributes() {
        stubTarget("sales", "orders", List.of(column("tenant_id", "VARCHAR")),
                attributeDef("a1", "org", UserAttributeType.STRING));
        UserAttributeDef def = attributeModel("org", UserAttributeType.STRING);
        when(userAttributeService.resolveUserAttributes("u-1"))
                .thenReturn(List.of(new UserAttributeState(def, "acme")));

        RowPolicyPreview preview = service.preview("ds-1", draft("tenant_id = _attr.org"));

        assertThat(preview.renderedPredicate()).isEqualTo("tenant_id = 'acme'");
        assertThat(preview.attributes()).singleElement().satisfies(attribute -> {
            assertThat(attribute.key()).isEqualTo("org");
            assertThat(attribute.value()).isEqualTo("acme");
            assertThat(attribute.set()).isTrue();
        });
        assertThat(preview.warnings()).isEmpty();
        verify(permissionService).requireDataSource("ds-1", Permission.EDIT);
    }

    @Test
    @DisplayName("preview warns when the current user has no value")
    void previewWarnsOnMissingAttribute() {
        stubTarget("sales", "orders", List.of(column("tenant_id", "VARCHAR")),
                attributeDef("a1", "org", UserAttributeType.STRING));
        UserAttributeDef def = attributeModel("org", UserAttributeType.STRING);
        when(userAttributeService.resolveUserAttributes("u-1"))
                .thenReturn(List.of(new UserAttributeState(def, null)));

        RowPolicyPreview preview = service.preview("ds-1", draft("tenant_id = _attr.org"));

        assertThat(preview.renderedPredicate()).isEqualTo("tenant_id = NULL");
        assertThat(preview.warnings()).anyMatch(warning -> warning.contains("not set"));
    }

    @Test
    @DisplayName("data source deletion cascades policy cleanup")
    void dataSourceDeletionCascadesPolicies() {
        when(policyDAO.findByDataSourceId("ds-1"))
                .thenReturn(List.of(policy("p1", "sales", "orders", "1 = 1", true),
                        policy("p2", "sales", "customers", "1 = 1", true)));

        service.onDataSourceDeleted("ds-1");

        verify(attributeRefDAO).deleteByPolicyIdIn(List.of("p1", "p2"));
        verify(policyDAO).deleteByDataSourceId("ds-1");
    }

    private void stubTarget(String schema, String tableName, List<ColumnInfoPO> columns,
                            UserAttributeDefPO... defs) {
        lenient().when(dataSourceDAO.findById("ds-1"))
                .thenReturn(Optional.of(dataSource(DbType.MYSQL, schema)));
        lenient().when(tableInfoDAO.findFirstByDataSourceIdAndSchemaAndNameIgnoreCase(
                        "ds-1", schema, tableName))
                .thenReturn(Optional.of(table("t1", schema, tableName)));
        lenient().when(columnInfoDAO.findByTableId("t1")).thenReturn(columns);
        lenient().when(attributeDefDAO.findAll()).thenReturn(List.of(defs));
    }

    private static RowPolicy draft(String predicate) {
        RowPolicy policy = new RowPolicy();
        policy.setSchema("sales");
        policy.setTableName("orders");
        policy.setPredicate(predicate);
        policy.setEnabled(true);
        policy.setCreatedBy("u-1");
        policy.setUpdatedBy("u-1");
        return policy;
    }

    private static DataSourcePO dataSource(DbType type, String defaultSchema) {
        DataSourcePO po = new DataSourcePO();
        po.setId("ds-1");
        po.setType(type);
        po.setDefaultSchema(defaultSchema);
        return po;
    }

    private static TableInfoPO table(String id, String schema, String name) {
        TableInfoPO po = new TableInfoPO();
        po.setId(id);
        po.setSchema(schema);
        po.setName(name);
        po.setDeleted(false);
        return po;
    }

    private static ColumnInfoPO column(String name, String type) {
        ColumnInfoPO po = new ColumnInfoPO();
        po.setName(name);
        po.setColumnType(type);
        return po;
    }

    private static UserAttributeDefPO attributeDef(String id, String key, UserAttributeType type) {
        UserAttributeDefPO po = new UserAttributeDefPO();
        po.setId(id);
        po.setAttributeKey(key);
        po.setDisplayName(key);
        po.setAttributeType(type);
        return po;
    }

    private static UserAttributeDef attributeModel(String key, UserAttributeType type) {
        UserAttributeDef def = new UserAttributeDef();
        def.setKey(key);
        def.setDisplayName(key);
        def.setType(type);
        return def;
    }

    private static RowPolicyPO policy(String id, String schema, String table, String predicate,
                                      boolean enabled) {
        RowPolicyPO po = new RowPolicyPO();
        po.setId(id);
        po.setDataSourceId("ds-1");
        po.setSchemaName(schema);
        po.setTableName(table);
        po.setPredicate(predicate);
        po.setEnabled(enabled);
        return po;
    }

    private static RowPolicyAttributeRefPO reference(String policyId, String attributeId) {
        RowPolicyAttributeRefPO po = new RowPolicyAttributeRefPO();
        po.setPolicyId(policyId);
        po.setAttributeId(attributeId);
        return po;
    }
}
