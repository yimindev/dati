package com.dati.mcp.domain.service;

import com.dati.auth.authentication.User;
import com.dati.base.RequestContext;
import com.dati.common.template.HandlebarsStyleParser;
import com.dati.common.template.SqlRenderer;
import com.dati.datasource.domain.model.DataSource;
import com.dati.datasource.domain.service.DataSourceService;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.db.DbType;
import com.dati.db.HikariPoolManager;
import com.dati.db.JdbcConnector;
import com.dati.db.rewrite.jsqlparser.JsqlParserPolicyPredicateEngine;
import com.dati.db.rewrite.jsqlparser.JsqlParserRewriteEngine;
import com.dati.mcp.domain.model.McpDataScopeAccessMode;
import com.dati.mcp.domain.model.McpDataScopeType;
import com.dati.mcp.domain.model.McpServiceDataScope;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.domain.model.ToolConfig;
import com.dati.mcp.domain.model.ToolError;
import com.dati.mcp.domain.model.ToolParameter;
import com.dati.mcp.domain.model.param.ExecuteSqlArgs;
import com.dati.mcp.server.pojo.SqlExecution;
import com.dati.mcp.server.pojo.StatementResult;
import com.dati.permission.domain.model.RowPolicy;
import com.dati.permission.domain.model.UserAttributeDef;
import com.dati.permission.domain.model.UserAttributeState;
import com.dati.permission.domain.model.UserAttributeType;
import com.dati.permission.domain.service.PermissionService;
import com.dati.permission.domain.service.RowPolicyService;
import com.dati.permission.domain.service.UserAttributeService;
import com.dati.semantic.repository.dao.SubjectDAO;
import com.dati.semantic.repository.dao.SubjectTableDAO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("Row policy executor integration tests")
class RowPolicyExecutorIntegrationTest {

    private static final String DS_ID = "ds-1";
    private static final String JDBC_URL =
            "jdbc:h2:mem:row_policy_executor;DB_CLOSE_DELAY=-1;MODE=PostgreSQL";

    @Mock
    private DataSourceService dataSourceService;

    @Mock
    private TableAutoRegistrationService tableAutoRegistrationService;

    @Mock
    private RowPolicyService rowPolicyService;

    @Mock
    private UserAttributeService userAttributeService;

    @Mock
    private PermissionService permissionService;

    private ExecuteSqlExecutor executeSqlExecutor;
    private ParameterizedSqlExecutor parameterizedSqlExecutor;
    private JdbcConnector connector;

    @BeforeEach
    void setUp() throws Exception {
        DataSource dataSource = new DataSource();
        dataSource.setId(DS_ID);
        dataSource.setType(DbType.POSTGRESQL);
        dataSource.setJdbcUrl(JDBC_URL);
        dataSource.setUsername("sa");
        dataSource.setPassword("");
        dataSource.setDefaultSchema("PUBLIC");
        when(dataSourceService.getDataSourceInternal(DS_ID)).thenReturn(Optional.of(dataSource));
        connector = new JdbcConnector(dataSource);

        try (Connection connection = DriverManager.getConnection(JDBC_URL, "sa", "");
             Statement statement = connection.createStatement()) {
            statement.execute("DROP ALL OBJECTS");
            statement.execute("CREATE TABLE orders (id INT PRIMARY KEY, tenant_id VARCHAR(20))");
            statement.execute("INSERT INTO orders VALUES (1, 'acme'), (2, 'beta')");
        }

        ScopeValidator scopeValidator = new ScopeValidator(
                org.mockito.Mockito.mock(TableInfoDAO.class),
                org.mockito.Mockito.mock(SubjectTableDAO.class),
                org.mockito.Mockito.mock(SubjectDAO.class));
        RowPolicyEnforcer enforcer = new RowPolicyEnforcer(rowPolicyService, userAttributeService,
                permissionService, new SystemVariableResolver(),
                new JsqlParserPolicyPredicateEngine(), new JsqlParserRewriteEngine());
        executeSqlExecutor = new ExecuteSqlExecutor(scopeValidator, dataSourceService,
                tableAutoRegistrationService, enforcer);
        parameterizedSqlExecutor = new ParameterizedSqlExecutor(scopeValidator, dataSourceService,
                new HandlebarsStyleParser(), new SqlRenderer(), new SystemVariableResolver(), enforcer);

        when(rowPolicyService.findEnabled(DS_ID))
                .thenReturn(List.of(policy("PUBLIC", "orders", "tenant_id = _attr.org")));
        lenient().when(userAttributeService.resolveUserAttributes("u-acme"))
                .thenReturn(List.of(attribute("org", "acme")));
        lenient().when(userAttributeService.resolveUserAttributes("u-beta"))
                .thenReturn(List.of(attribute("org", "beta")));
        lenient().when(permissionService.isAdmin(anyString())).thenReturn(false);
        lenient().when(permissionService.isAdmin("root")).thenReturn(true);
    }

    @AfterEach
    void tearDown() {
        HikariPoolManager.close(connector);
        RequestContext.clear();
    }

    @Test
    @DisplayName("two users see different rows of the same table")
    void twoUsersSeeDifferentRows() {
        assertRows(asUser("u-acme", "alice"), List.of("acme"));
        assertRows(asUser("u-beta", "bob"), List.of("beta"));
    }

    @Test
    @DisplayName("the executed SQL contains the injected predicate")
    void executedSqlContainsPredicate() {
        SqlExecution execution = execute("u-acme", "alice",
                "SELECT id, tenant_id FROM orders ORDER BY id");

        assertThat(execution.executedSql()).contains("tenant_id = 'acme'");
        assertThat(execution.executedSql()).contains("(SELECT * FROM orders");
    }

    @Test
    @DisplayName("an administrator sees all rows")
    void adminSeesAllRows() {
        SqlExecution execution = execute("root", "root",
                "SELECT id, tenant_id FROM orders ORDER BY id");

        assertThat(rows(execution)).hasSize(2);
        assertThat(execution.executedSql()).doesNotContain("tenant_id = 'acme'");
    }

    @Test
    @DisplayName("parameterized SQL keeps its binding and applies the filter")
    void parameterizedSqlAppliesFilter() {
        ToolConfig.ParamSqlConfig config = new ToolConfig.ParamSqlConfig();
        config.setDataSourceId(DS_ID);
        config.setSqlTemplate("SELECT id, tenant_id FROM orders WHERE id = {{id}} ORDER BY id");
        config.setParameters(List.of(new ToolParameter("id", "Number", true, null, null)));
        ToolExecutionContext ctx = new ToolExecutionContext("svc-1", McpToolType.PARAMETERIZED_SQL,
                config, Map.of("id", 1), scope());

        RequestContext.setUser(user("u-acme", "alice"));
        SqlExecution execution = (SqlExecution) parameterizedSqlExecutor.execute(ctx);

        assertThat(execution.executedSql()).contains("tenant_id = 'acme'");
        assertThat(rows(execution)).hasSize(1);
        assertThat(execution.bindings()).containsExactly(1);
    }

    @Test
    @DisplayName("writes to a protected table are rejected and leave data unchanged")
    void writeToProtectedTableIsRejected() {
        ToolConfig.ExecuteSqlConfig config = new ToolConfig.ExecuteSqlConfig();
        config.getSqlPolicy().setAllowDelete(true);
        ToolExecutionContext ctx = new ToolExecutionContext("svc-1", McpToolType.EXECUTE_SQL,
                config, new ExecuteSqlArgs(DS_ID, "DELETE FROM orders"), scope());

        RequestContext.setUser(user("u-acme", "alice"));

        assertThatThrownBy(() -> executeSqlExecutor.execute(ctx))
                .isInstanceOf(ToolExecuteException.class)
                .satisfies(error -> assertThat(((ToolExecuteException) error).getToolError())
                        .isEqualTo(ToolError.ROW_POLICY_WRITE_UNSUPPORTED));

        RequestContext.setUser(user("root", "root"));
        SqlExecution execution = execute("root", "root",
                "SELECT id, tenant_id FROM orders ORDER BY id");
        assertThat(rows(execution)).hasSize(2);
    }

    private SqlExecution asUser(String userId, String userName) {
        return execute(userId, userName, "SELECT id, tenant_id FROM orders ORDER BY id");
    }

    private SqlExecution execute(String userId, String userName, String sql) {
        RequestContext.setUser(user(userId, userName));
        ToolExecutionContext ctx = new ToolExecutionContext("svc-1", McpToolType.EXECUTE_SQL,
                new ToolConfig.ExecuteSqlConfig(), new ExecuteSqlArgs(DS_ID, sql), scope());
        return (SqlExecution) executeSqlExecutor.execute(ctx);
    }

    private void assertRows(SqlExecution execution, List<String> expectedTenants) {
        assertThat(rows(execution)).extracting(row -> row.get(1))
                .containsExactlyElementsOf(expectedTenants);
    }

    private static List<List<Object>> rows(SqlExecution execution) {
        StatementResult result = execution.results().getFirst();
        assertThat(result).isInstanceOf(StatementResult.SelectResult.class);
        return ((StatementResult.SelectResult) result).rows();
    }

    private static List<McpServiceDataScope> scope() {
        McpServiceDataScope scope = new McpServiceDataScope();
        scope.setServiceId("svc-1");
        scope.setScopeType(McpDataScopeType.DATA_SOURCE);
        scope.setReferenceId(DS_ID);
        scope.setAccessMode(McpDataScopeAccessMode.SCHEMA_SCOPE);
        scope.setAllowedSchemas(List.of("PUBLIC"));
        return List.of(scope);
    }

    private static User user(String id, String name) {
        User user = new User();
        user.setId(id);
        user.setName(name);
        return user;
    }

    private static RowPolicy policy(String schema, String table, String predicate) {
        RowPolicy policy = new RowPolicy();
        policy.setDataSourceId(DS_ID);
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
}
