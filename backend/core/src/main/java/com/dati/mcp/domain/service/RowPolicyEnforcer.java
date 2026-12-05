package com.dati.mcp.domain.service;

import com.dati.auth.authentication.User;
import com.dati.base.RequestContext;
import com.dati.db.DbType;
import com.dati.db.analysis.SqlAnalysisResult;
import com.dati.db.analysis.SqlAnalyzer;
import com.dati.db.analysis.SqlOperationType;
import com.dati.db.analysis.TableRef;
import com.dati.db.rewrite.RewriteResult;
import com.dati.db.rewrite.RowRewriteException;
import com.dati.db.rewrite.SqlRewriteEngine;
import com.dati.db.rewrite.TableKey;
import com.dati.mcp.domain.model.ToolError;
import com.dati.permission.domain.model.PrincipalContext;
import com.dati.permission.domain.model.RowPolicy;
import com.dati.permission.domain.model.UserAttributeState;
import com.dati.permission.domain.service.PermissionService;
import com.dati.permission.domain.service.PolicyPredicateEngine;
import com.dati.permission.domain.service.RowPolicyService;
import com.dati.permission.domain.service.UserAttributeService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Applies row policies to one SQL request: writes to protected tables are rejected,
 * SELECTs are rewritten, and every failure path is fail-closed.
 */
@Slf4j
@Component
public class RowPolicyEnforcer {

    private final RowPolicyService rowPolicyService;
    private final UserAttributeService userAttributeService;
    private final PermissionService permissionService;
    private final SystemVariableResolver systemVariableResolver;
    private final PolicyPredicateEngine predicateEngine;
    private final SqlRewriteEngine rewriteEngine;

    public RowPolicyEnforcer(RowPolicyService rowPolicyService,
                             UserAttributeService userAttributeService,
                             PermissionService permissionService,
                             SystemVariableResolver systemVariableResolver,
                             PolicyPredicateEngine predicateEngine,
                             SqlRewriteEngine rewriteEngine) {
        this.rowPolicyService = rowPolicyService;
        this.userAttributeService = userAttributeService;
        this.permissionService = permissionService;
        this.systemVariableResolver = systemVariableResolver;
        this.predicateEngine = predicateEngine;
        this.rewriteEngine = rewriteEngine;
    }

    /**
     * Returns the SQL to execute: the original text when no filter applies, otherwise
     * the rewritten SQL whose protected table references are wrapped by derived tables.
     *
     * @param placeholders number of bind placeholders in the original SQL; used to verify
     *                     that the rewrite did not change binding order or count
     */
    public String enforce(String sql, SqlAnalysisResult analysis, String dataSourceId,
                          String defaultSchema, DbType dbType, int placeholders) {
        List<RowPolicy> enabled = rowPolicyService.findEnabled(dataSourceId);
        if (enabled.isEmpty()) {
            return sql;
        }
        SqlAnalysisResult analyzed = analysis == null ? SqlAnalyzer.analyze(sql) : analysis;
        if (analyzed.statements().isEmpty()) {
            throw failed("SQL could not be analyzed");
        }
        List<SqlOperationType> types = analyzed.statementTypes();
        if (types.contains(SqlOperationType.OTHER)) {
            throw failed("unsupported statement type");
        }
        if (types.contains(SqlOperationType.SET)) {
            throw failed("SET/USE is not allowed while row policies are active");
        }

        String effectiveDefaultSchema = trimToNull(defaultSchema);
        Map<TableKey, RowPolicy> byTable = enabled.stream()
                .collect(Collectors.toMap(
                        policy -> new TableKey(policy.getSchema(), policy.getTableName()),
                        Function.identity(),
                        (first, ignored) -> first));
        Set<TableRef> allTables = new LinkedHashSet<>(analyzed.referencedTables());
        allTables.addAll(analyzed.createdTables());
        Set<TableKey> protectedTables =
                resolveProtectedTables(allTables, effectiveDefaultSchema, byTable);
        if (protectedTables.isEmpty()) {
            return sql;
        }

        rejectNonSelectStatements(analyzed, protectedTables, effectiveDefaultSchema);
        if (analyzed.isMulti() && types.stream().anyMatch(type -> type != SqlOperationType.SELECT)) {
            throw failed("multi-statement batch with row-protected tables is not supported");
        }

        PrincipalContext principal = principal();
        Map<String, Object> systemVariables = systemVariableResolver.resolve();
        Map<TableKey, String> filters = new LinkedHashMap<>();
        for (TableKey table : protectedTables) {
            RowPolicy policy = byTable.get(table);
            try {
                filters.put(table, predicateEngine.render(policy.getPredicate(),
                        principal.attributes(), systemVariables, dbType));
            } catch (RuntimeException e) {
                log.warn("Cannot render row policy for {}: {}", table.qualifiedName(), e.getMessage());
                throw failed("cannot render row policy for " + table.qualifiedName());
            }
        }

        RewriteResult rewritten;
        try {
            rewritten = rewriteEngine.rewrite(sql, effectiveDefaultSchema, filters);
            if (!rewritten.applied()) {
                throw failed("row filter was not applied");
            }
            rewriteEngine.assertRewritten(rewritten.sql(), effectiveDefaultSchema,
                    filters.keySet(), placeholders);
        } catch (RowRewriteException e) {
            log.warn("Row policy rewrite failed: {}", e.getMessage());
            throw failed(e.getMessage());
        }

        if (principal.admin()) {
            log.info("Row policy bypassed by admin {} on data source {}",
                    principal.name(), dataSourceId);
            return sql;
        }
        return rewritten.sql();
    }

    private void rejectNonSelectStatements(SqlAnalysisResult analysis, Set<TableKey> protectedTables,
                                           String defaultSchema) {
        for (SqlAnalysisResult.StatementAnalysis statement : analysis.statements()) {
            if (statement.type() == SqlOperationType.SELECT) {
                continue;
            }
            Set<TableRef> statementTables = new LinkedHashSet<>(statement.referencedTables());
            statementTables.addAll(statement.createdTables());
            TableKey hit = firstProtected(statementTables, protectedTables, defaultSchema);
            if (hit == null) {
                continue;
            }
            if (isWrite(statement.type())) {
                throw new ToolExecuteException(ToolError.ROW_POLICY_WRITE_UNSUPPORTED,
                        hit.qualifiedName());
            }
            throw failed(statement.type() + " is not allowed on row-protected table "
                    + hit.qualifiedName());
        }
    }

    private Set<TableKey> resolveProtectedTables(Set<TableRef> references, String defaultSchema,
                                                 Map<TableKey, RowPolicy> byTable) {
        Set<TableKey> protectedTables = new LinkedHashSet<>();
        for (TableRef reference : references) {
            String schema = reference.schema() != null ? reference.schema() : defaultSchema;
            if (schema == null) {
                throw failed("cannot resolve schema for table " + reference.name());
            }
            TableKey key = new TableKey(schema, reference.name());
            if (byTable.containsKey(key)) {
                protectedTables.add(key);
            }
        }
        return protectedTables;
    }

    private TableKey firstProtected(Set<TableRef> references, Set<TableKey> protectedTables,
                                    String defaultSchema) {
        for (TableRef reference : references) {
            String schema = reference.schema() != null ? reference.schema() : defaultSchema;
            if (schema == null) {
                continue;
            }
            TableKey key = new TableKey(schema, reference.name());
            if (protectedTables.contains(key)) {
                return key;
            }
        }
        return null;
    }

    private PrincipalContext principal() {
        User user = RequestContext.getUser();
        if (user == null) {
            return new PrincipalContext(null, null, null, Map.of(), false);
        }
        Map<String, UserAttributeState> attributes =
                userAttributeService.resolveUserAttributes(user.getId()).stream()
                        .collect(Collectors.toMap(
                                state -> state.definition().getKey(),
                                Function.identity(),
                                (first, ignored) -> first));
        return new PrincipalContext(user.getId(), user.getName(), user.getDisplayName(),
                attributes, permissionService.isAdmin(user.getName()));
    }

    private static boolean isWrite(SqlOperationType type) {
        return type == SqlOperationType.INSERT
                || type == SqlOperationType.UPDATE
                || type == SqlOperationType.DELETE
                || type == SqlOperationType.MERGE
                || type == SqlOperationType.DDL;
    }

    private static ToolExecuteException failed(String reason) {
        return new ToolExecuteException(ToolError.ROW_POLICY_ENFORCEMENT_FAILED, reason);
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
