package com.dati.mcp.domain.service;

import com.dati.auth.authentication.User;
import com.dati.base.RequestContext;
import com.dati.db.DbType;
import com.dati.db.analysis.SqlAnalyzer;
import com.dati.db.rewrite.jsqlparser.JsqlParserPolicyPredicateEngine;
import com.dati.db.rewrite.jsqlparser.JsqlParserRewriteEngine;
import com.dati.mcp.domain.model.ToolError;
import com.dati.permission.domain.model.RowPolicy;
import com.dati.permission.domain.model.UserAttributeDef;
import com.dati.permission.domain.model.UserAttributeState;
import com.dati.permission.domain.model.UserAttributeType;
import com.dati.permission.domain.service.PermissionService;
import com.dati.permission.domain.service.RowPolicyService;
import com.dati.permission.domain.service.UserAttributeService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("RowPolicyEnforcer unit tests")
class RowPolicyEnforcerTest {

    @Mock
    private RowPolicyService rowPolicyService;

    @Mock
    private UserAttributeService userAttributeService;

    @Mock
    private PermissionService permissionService;

    private RowPolicyEnforcer enforcer;

    @BeforeEach
    void setUp() {
        enforcer = new RowPolicyEnforcer(rowPolicyService, userAttributeService, permissionService,
                new SystemVariableResolver(), new JsqlParserPolicyPredicateEngine(),
                new JsqlParserRewriteEngine());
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
    @DisplayName("rewrites SELECTs on protected tables")
    void rewritesSelectOnProtectedTable() {
        when(rowPolicyService.findEnabled("ds-1"))
                .thenReturn(List.of(policy("public", "orders", "tenant_id = _attr.org")));
        when(userAttributeService.resolveUserAttributes("u-1"))
                .thenReturn(List.of(attribute("org", "acme")));

        String rewritten = enforce("SELECT id FROM orders", "public", 0);

        assertThat(rewritten).contains("(SELECT * FROM orders");
        assertThat(rewritten).contains("tenant_id = 'acme'");
        assertThat(rewritten).isNotEqualTo("SELECT id FROM orders");
    }

    @Test
    @DisplayName("leaves unprotected tables untouched")
    void leavesUnprotectedTablesUntouched() {
        when(rowPolicyService.findEnabled("ds-1"))
                .thenReturn(List.of(policy("public", "orders", "tenant_id = _attr.org")));

        assertThat(enforce("SELECT id FROM customers", "public", 0))
                .isEqualTo("SELECT id FROM customers");
    }

    @Test
    @DisplayName("returns the original SQL when no policy is enabled")
    void returnsOriginalWhenNoPolicy() {
        when(rowPolicyService.findEnabled("ds-1")).thenReturn(List.of());

        assertThat(enforce("SELECT id FROM orders", "public", 0))
                .isEqualTo("SELECT id FROM orders");
    }

    @Test
    @DisplayName("administrators bypass filtering")
    void adminBypassesFiltering() {
        when(rowPolicyService.findEnabled("ds-1"))
                .thenReturn(List.of(policy("public", "orders", "tenant_id = _attr.org")));
        when(userAttributeService.resolveUserAttributes("u-1"))
                .thenReturn(List.of(attribute("org", "acme")));
        when(permissionService.isAdmin("alice")).thenReturn(true);

        assertThat(enforce("SELECT id FROM orders", "public", 0))
                .isEqualTo("SELECT id FROM orders");
    }

    @Test
    @DisplayName("rejects DELETE on a protected table")
    void rejectsDeleteOnProtectedTable() {
        when(rowPolicyService.findEnabled("ds-1"))
                .thenReturn(List.of(policy("public", "orders", "tenant_id = _attr.org")));

        assertEnforcementFailed(() -> enforce("DELETE FROM orders", "public", 0),
                ToolError.ROW_POLICY_WRITE_UNSUPPORTED);
    }

    @Test
    @DisplayName("rejects INSERT SELECT from a protected table")
    void rejectsInsertSelectFromProtectedTable() {
        when(rowPolicyService.findEnabled("ds-1"))
                .thenReturn(List.of(policy("public", "orders", "tenant_id = _attr.org")));

        assertEnforcementFailed(() -> enforce(
                        "INSERT INTO archive SELECT * FROM orders", "public", 0),
                ToolError.ROW_POLICY_WRITE_UNSUPPORTED);
    }

    @Test
    @DisplayName("rejects CTAS from a protected table")
    void rejectsCtasFromProtectedTable() {
        when(rowPolicyService.findEnabled("ds-1"))
                .thenReturn(List.of(policy("public", "orders", "tenant_id = _attr.org")));

        assertEnforcementFailed(() -> enforce(
                        "CREATE TABLE archive AS SELECT * FROM orders", "public", 0),
                ToolError.ROW_POLICY_WRITE_UNSUPPORTED);
    }

    @Test
    @DisplayName("rejects CREATE TABLE with a protected table name")
    void rejectsCreateTableWithProtectedName() {
        when(rowPolicyService.findEnabled("ds-1"))
                .thenReturn(List.of(policy("public", "orders", "tenant_id = _attr.org")));

        assertEnforcementFailed(() -> enforce(
                        "CREATE TABLE orders (id INT)", "public", 0),
                ToolError.ROW_POLICY_WRITE_UNSUPPORTED);
    }

    @Test
    @DisplayName("rejects DROP TABLE on a protected table")
    void rejectsDropTableOnProtectedTable() {
        when(rowPolicyService.findEnabled("ds-1"))
                .thenReturn(List.of(policy("public", "orders", "tenant_id = _attr.org")));

        assertEnforcementFailed(() -> enforce("DROP TABLE orders", "public", 0),
                ToolError.ROW_POLICY_WRITE_UNSUPPORTED);
    }

    @Test
    @DisplayName("rejects ALTER TABLE on a protected table")
    void rejectsAlterTableOnProtectedTable() {
        when(rowPolicyService.findEnabled("ds-1"))
                .thenReturn(List.of(policy("public", "orders", "tenant_id = _attr.org")));

        assertEnforcementFailed(() -> enforce(
                        "ALTER TABLE orders ADD COLUMN note VARCHAR(20)", "public", 0),
                ToolError.ROW_POLICY_WRITE_UNSUPPORTED);
    }

    @Test
    @DisplayName("rejects SET while policies are active")
    void rejectsSetWhilePoliciesAreActive() {
        when(rowPolicyService.findEnabled("ds-1"))
                .thenReturn(List.of(policy("public", "orders", "tenant_id = _attr.org")));

        assertEnforcementFailed(() -> enforce("SET search_path = other", "public", 0),
                ToolError.ROW_POLICY_ENFORCEMENT_FAILED);
    }

    @Test
    @DisplayName("rejects EXPLAIN on a protected table")
    void rejectsExplainOnProtectedTable() {
        when(rowPolicyService.findEnabled("ds-1"))
                .thenReturn(List.of(policy("public", "orders", "tenant_id = _attr.org")));

        assertEnforcementFailed(() -> enforce("EXPLAIN SELECT * FROM orders", "public", 0),
                ToolError.ROW_POLICY_ENFORCEMENT_FAILED);
    }

    @Test
    @DisplayName("rejects DESCRIBE on a protected table")
    void rejectsDescribeOnProtectedTable() {
        when(rowPolicyService.findEnabled("ds-1"))
                .thenReturn(List.of(policy("public", "orders", "tenant_id = _attr.org")));

        assertEnforcementFailed(() -> enforce("DESCRIBE orders", "public", 0),
                ToolError.ROW_POLICY_ENFORCEMENT_FAILED);
    }

    @Test
    @DisplayName("rejects FOR UPDATE on a protected table")
    void rejectsForUpdateOnProtectedTable() {
        when(rowPolicyService.findEnabled("ds-1"))
                .thenReturn(List.of(policy("public", "orders", "tenant_id = _attr.org")));
        when(userAttributeService.resolveUserAttributes("u-1"))
                .thenReturn(List.of(attribute("org", "acme")));

        assertEnforcementFailed(() -> enforce(
                        "SELECT * FROM orders FOR UPDATE", "public", 0),
                ToolError.ROW_POLICY_ENFORCEMENT_FAILED);
    }

    @Test
    @DisplayName("rejects SELECT INTO from a protected table")
    void rejectsSelectIntoFromProtectedTable() {
        when(rowPolicyService.findEnabled("ds-1"))
                .thenReturn(List.of(policy("public", "orders", "tenant_id = _attr.org")));
        when(userAttributeService.resolveUserAttributes("u-1"))
                .thenReturn(List.of(attribute("org", "acme")));

        assertEnforcementFailed(() -> enforce(
                        "SELECT * INTO archive FROM orders", "public", 0),
                ToolError.ROW_POLICY_ENFORCEMENT_FAILED);
    }

    @Test
    @DisplayName("rejects a mixed transaction batch containing a protected table")
    void rejectsMixedTransactionBatch() {
        when(rowPolicyService.findEnabled("ds-1"))
                .thenReturn(List.of(policy("public", "orders", "tenant_id = _attr.org")));

        assertEnforcementFailed(() -> enforce(
                        "BEGIN; SELECT * FROM orders; COMMIT", "public", 0),
                ToolError.ROW_POLICY_ENFORCEMENT_FAILED);
    }

    @Test
    @DisplayName("rewrites every SELECT in a multi-select batch")
    void rewritesMultiSelectBatch() {
        when(rowPolicyService.findEnabled("ds-1"))
                .thenReturn(List.of(policy("public", "orders", "tenant_id = _attr.org")));
        when(userAttributeService.resolveUserAttributes("u-1"))
                .thenReturn(List.of(attribute("org", "acme")));

        String rewritten = enforce(
                "SELECT id FROM orders; SELECT id FROM orders", "public", 0);

        assertThat(rewritten.split("tenant_id = 'acme'", -1)).hasSize(3);
    }

    @Test
    @DisplayName("renders a missing attribute as NULL")
    void rendersMissingAttributeAsNull() {
        when(rowPolicyService.findEnabled("ds-1"))
                .thenReturn(List.of(policy("public", "orders", "tenant_id = _attr.org")));
        when(userAttributeService.resolveUserAttributes("u-1"))
                .thenReturn(List.of(attribute("org", null)));

        assertThat(enforce("SELECT id FROM orders", "public", 0))
                .contains("tenant_id = NULL");
    }

    @Test
    @DisplayName("fails closed when the default schema is missing")
    void failsClosedWhenSchemaMissing() {
        when(rowPolicyService.findEnabled("ds-1"))
                .thenReturn(List.of(policy("public", "orders", "tenant_id = _attr.org")));

        assertEnforcementFailed(() -> enforce("SELECT id FROM orders", null, 0),
                ToolError.ROW_POLICY_ENFORCEMENT_FAILED);
    }

    @Test
    @DisplayName("resolves an explicitly qualified table with no default schema")
    void resolvesQualifiedTableWithoutDefaultSchema() {
        when(rowPolicyService.findEnabled("ds-1"))
                .thenReturn(List.of(policy("public", "orders", "tenant_id = _attr.org")));
        when(userAttributeService.resolveUserAttributes("u-1"))
                .thenReturn(List.of(attribute("org", "acme")));

        assertThat(enforce("SELECT id FROM public.orders", null, 0))
                .contains("tenant_id = 'acme'");
    }

    @Test
    @DisplayName("preserves bind placeholders")
    void preservesBindPlaceholders() {
        when(rowPolicyService.findEnabled("ds-1"))
                .thenReturn(List.of(policy("public", "orders", "tenant_id = _attr.org")));
        when(userAttributeService.resolveUserAttributes("u-1"))
                .thenReturn(List.of(attribute("org", "acme")));

        String rewritten = enforce("SELECT id FROM orders WHERE id = ?", "public", 1);

        assertThat(rewritten).contains("tenant_id = 'acme'");
        assertThat(rewritten).contains("?");
    }

    @Test
    @DisplayName("rejects a placeholder count change")
    void rejectsPlaceholderCountChange() {
        when(rowPolicyService.findEnabled("ds-1"))
                .thenReturn(List.of(policy("public", "orders", "tenant_id = _attr.org")));
        when(userAttributeService.resolveUserAttributes("u-1"))
                .thenReturn(List.of(attribute("org", "acme")));

        assertEnforcementFailed(() -> enforce("SELECT id FROM orders WHERE id = ?", "public", 0),
                ToolError.ROW_POLICY_ENFORCEMENT_FAILED);
    }

    private String enforce(String sql, String defaultSchema, int placeholders) {
        return enforcer.enforce(sql, SqlAnalyzer.analyze(sql), "ds-1", defaultSchema,
                DbType.POSTGRESQL, placeholders);
    }

    private static RowPolicy policy(String schema, String table, String predicate) {
        RowPolicy policy = new RowPolicy();
        policy.setDataSourceId("ds-1");
        policy.setSchema(schema);
        policy.setTableName(table);
        policy.setPredicate(predicate);
        policy.setEnabled(true);
        return policy;
    }

    private static UserAttributeState attribute(String key, String value) {
        UserAttributeDef definition = new UserAttributeDef();
        definition.setKey(key);
        definition.setDisplayName(key);
        definition.setType(UserAttributeType.STRING);
        return new UserAttributeState(definition, value);
    }

    private static void assertEnforcementFailed(org.assertj.core.api.ThrowableAssert.ThrowingCallable action,
                                                ToolError expected) {
        assertThatThrownBy(action)
                .isInstanceOf(ToolExecuteException.class)
                .satisfies(error -> assertThat(((ToolExecuteException) error).getToolError())
                        .isEqualTo(expected));
    }
}
