package com.dati.permission.domain.service;

import com.dati.auth.authentication.User;
import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.common.SystemVariableNames;
import com.dati.datasource.repository.dao.ColumnInfoDAO;
import com.dati.datasource.repository.dao.DataSourceDAO;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.datasource.repository.po.ColumnInfoPO;
import com.dati.datasource.repository.po.DataSourcePO;
import com.dati.datasource.repository.po.TableInfoPO;
import com.dati.db.DbType;
import com.dati.permission.domain.model.AuditAction;
import com.dati.permission.domain.model.AuditTargetType;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.model.RowPolicy;
import com.dati.permission.domain.model.RowPolicyPreview;
import com.dati.permission.domain.model.RowPolicySaveResult;
import com.dati.permission.domain.model.RowPolicyStatus;
import com.dati.permission.domain.model.RowPolicyView;
import com.dati.permission.domain.model.UserAttributeState;
import com.dati.permission.domain.model.UserAttributeType;
import com.dati.permission.repository.dao.RowPolicyAttributeRefDAO;
import com.dati.permission.repository.dao.RowPolicyDAO;
import com.dati.permission.repository.dao.UserAttributeDefDAO;
import com.dati.permission.repository.mapper.RowPolicyMapper;
import com.dati.permission.repository.po.RowPolicyAttributeRefPO;
import com.dati.permission.repository.po.RowPolicyPO;
import com.dati.permission.repository.po.UserAttributeDefPO;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/** Row policy management: CRUD, target validation, preview and attribute references. */
@Service
public class RowPolicyService {

    private static final Set<DbType> SUPPORTED_DB_TYPES = Set.of(
            DbType.MYSQL, DbType.MARIADB, DbType.POSTGRESQL);

    private final RowPolicyDAO policyDAO;
    private final RowPolicyAttributeRefDAO attributeRefDAO;
    private final TableInfoDAO tableInfoDAO;
    private final ColumnInfoDAO columnInfoDAO;
    private final DataSourceDAO dataSourceDAO;
    private final UserAttributeDefDAO attributeDefDAO;
    private final UserAttributeService userAttributeService;
    private final RowPermissionAuditService auditService;
    private final PermissionService permissionService;
    private final PolicyPredicateEngine predicateEngine;

    public RowPolicyService(RowPolicyDAO policyDAO,
                            RowPolicyAttributeRefDAO attributeRefDAO,
                            TableInfoDAO tableInfoDAO,
                            ColumnInfoDAO columnInfoDAO,
                            DataSourceDAO dataSourceDAO,
                            UserAttributeDefDAO attributeDefDAO,
                            UserAttributeService userAttributeService,
                            RowPermissionAuditService auditService,
                            PermissionService permissionService,
                            PolicyPredicateEngine predicateEngine) {
        this.policyDAO = policyDAO;
        this.attributeRefDAO = attributeRefDAO;
        this.tableInfoDAO = tableInfoDAO;
        this.columnInfoDAO = columnInfoDAO;
        this.dataSourceDAO = dataSourceDAO;
        this.attributeDefDAO = attributeDefDAO;
        this.userAttributeService = userAttributeService;
        this.auditService = auditService;
        this.permissionService = permissionService;
        this.predicateEngine = predicateEngine;
    }

    /** Enabled policies for runtime enforcement; internal, no data-source ACL check. */
    @Transactional(readOnly = true)
    public List<RowPolicy> findEnabled(String dataSourceId) {
        return policyDAO.findByDataSourceIdAndEnabledTrue(dataSourceId).stream()
                .map(RowPolicyMapper::toModel)
                .toList();
    }

    /** Whether the table currently has an enabled row policy; used by metadata sample hiding. */
    @Transactional(readOnly = true)
    public boolean hasEnabledPolicy(String dataSourceId, String schema, String tableName) {
        if (dataSourceId == null || schema == null || tableName == null) {
            return false;
        }
        return policyDAO.findFirstByDataSourceIdAndSchemaNameIgnoreCaseAndTableNameIgnoreCase(
                        dataSourceId, schema, tableName)
                .map(RowPolicyPO::isEnabled)
                .orElse(false);
    }

    @Transactional(readOnly = true)
    public List<RowPolicyView> list(String dataSourceId) {
        permissionService.requireDataSource(dataSourceId, Permission.VIEW);
        List<RowPolicyPO> policies =
                policyDAO.findByDataSourceIdOrderBySchemaNameAscTableNameAsc(dataSourceId);
        if (policies.isEmpty()) {
            return List.of();
        }
        String defaultSchema = dataSourceDAO.findById(dataSourceId)
                .map(DataSourcePO::getDefaultSchema)
                .orElse(null);
        Map<String, TableInfoPO> tables = tableInfoDAO.findByDataSourceId(dataSourceId).stream()
                .filter(table -> !Boolean.TRUE.equals(table.getDeleted()))
                .collect(Collectors.toMap(
                        table -> tableKey(table.getSchema() != null ? table.getSchema() : defaultSchema,
                                table.getName()),
                        table -> table,
                        (first, ignored) -> first));
        Map<String, String> keyById = attributeDefDAO.findAll().stream()
                .collect(Collectors.toMap(UserAttributeDefPO::getId,
                        UserAttributeDefPO::getAttributeKey, (first, ignored) -> first));
        Map<String, List<String>> refsByPolicy = new HashMap<>();
        List<String> policyIds = policies.stream().map(RowPolicyPO::getId).toList();
        for (RowPolicyAttributeRefPO ref : attributeRefDAO.findByPolicyIdIn(policyIds)) {
            String key = keyById.get(ref.getAttributeId());
            if (key != null) {
                refsByPolicy.computeIfAbsent(ref.getPolicyId(), ignored -> new ArrayList<>()).add(key);
            }
        }
        return policies.stream()
                .map(policy -> {
                    TableInfoPO table = tables.get(tableKey(policy.getSchemaName(), policy.getTableName()));
                    List<String> attributes = refsByPolicy.getOrDefault(policy.getId(), List.of())
                            .stream().sorted().toList();
                    return new RowPolicyView(
                            RowPolicyMapper.toModel(policy),
                            table == null ? RowPolicyStatus.UNMANAGED : RowPolicyStatus.NORMAL,
                            table == null ? null : table.getId(),
                            attributes);
                })
                .toList();
    }

    @Transactional
    public RowPolicySaveResult upsert(String dataSourceId, RowPolicy draft) {
        permissionService.requireDataSource(dataSourceId, Permission.EDIT);
        TargetContext target = requireTarget(dataSourceId, draft.getSchema(), draft.getTableName());
        String predicate = requirePredicate(draft.getPredicate());
        PolicyPredicateEngine.Validation validation =
                predicateEngine.validate(predicate, target.columnTypes(), target.attributeTypes());

        RowPolicyPO existing = policyDAO
                .findFirstByDataSourceIdAndSchemaNameIgnoreCaseAndTableNameIgnoreCase(
                        dataSourceId, target.schema(), target.table().getName())
                .orElse(null);
        boolean creating = existing == null;
        RowPolicyPO policy = creating ? new RowPolicyPO() : existing;
        Map<String, Object> oldValue = creating ? null
                : snapshot(policy, referencedKeys(policy.getId()));

        policy.setDataSourceId(dataSourceId);
        policy.setSchemaName(target.schema());
        policy.setTableName(target.table().getName());
        policy.setPredicate(predicate);
        policy.setEnabled(draft.isEnabled());
        policy.setDescription(draft.getDescription());
        String actor = RequestContext.currentUserId();
        if (creating) {
            policy.setCreatedBy(draft.getCreatedBy() != null ? draft.getCreatedBy() : actor);
        }
        policy.setUpdatedBy(draft.getUpdatedBy() != null ? draft.getUpdatedBy() : actor);
        policy = policyDAO.save(policy);

        replaceReferences(policy.getId(), validation.attributeKeys(), target.defsByKey());
        auditService.record(AuditTargetType.ROW_POLICY, policy.getId(), targetKey(policy),
                creating ? AuditAction.CREATE : AuditAction.UPDATE, oldValue,
                snapshot(policy, validation.attributeKeys().stream().sorted().toList()));
        return new RowPolicySaveResult(policy.getId(), validation.warnings());
    }

    @Transactional
    public void setEnabled(String dataSourceId, String policyId, boolean enabled) {
        permissionService.requireDataSource(dataSourceId, Permission.EDIT);
        RowPolicyPO policy = requirePolicy(dataSourceId, policyId);
        if (policy.isEnabled() == enabled) {
            return;
        }
        boolean previous = policy.isEnabled();
        policy.setEnabled(enabled);
        policy.setUpdatedBy(RequestContext.currentUserId());
        policyDAO.save(policy);
        auditService.record(AuditTargetType.ROW_POLICY, policy.getId(), targetKey(policy),
                enabled ? AuditAction.ENABLE : AuditAction.DISABLE,
                Map.of("enabled", previous), Map.of("enabled", enabled));
    }

    @Transactional
    public void delete(String dataSourceId, String policyId) {
        permissionService.requireDataSource(dataSourceId, Permission.EDIT);
        RowPolicyPO policy = requirePolicy(dataSourceId, policyId);
        Map<String, Object> oldValue = snapshot(policy, referencedKeys(policyId));
        attributeRefDAO.deleteByPolicyId(policyId);
        policyDAO.delete(policy);
        auditService.record(AuditTargetType.ROW_POLICY, policyId, targetKey(policy),
                AuditAction.DELETE, oldValue, null);
    }

    @Transactional(readOnly = true)
    public RowPolicyPreview preview(String dataSourceId, RowPolicy draft) {
        permissionService.requireDataSource(dataSourceId, Permission.EDIT);
        TargetContext target = requireTarget(dataSourceId, draft.getSchema(), draft.getTableName());
        String predicate = requirePredicate(draft.getPredicate());
        PolicyPredicateEngine.Validation validation =
                predicateEngine.validate(predicate, target.columnTypes(), target.attributeTypes());

        User user = RequestContext.getUser();
        List<UserAttributeState> states = user == null
                ? List.of()
                : userAttributeService.resolveUserAttributes(user.getId());
        Map<String, UserAttributeState> stateByKey = states.stream()
                .collect(Collectors.toMap(state -> state.definition().getKey(), state -> state,
                        (first, ignored) -> first));
        String rendered = predicateEngine.render(predicate, stateByKey,
                systemVariables(), target.dbType());

        LinkedHashSet<String> warnings = new LinkedHashSet<>(validation.warnings());
        List<RowPolicyPreview.AttributePreview> attributes = validation.attributeKeys().stream()
                .sorted()
                .map(key -> {
                    UserAttributeDefPO definition = target.defsByKey().get(key);
                    UserAttributeState state = stateByKey.get(key);
                    String value = state == null ? null : state.valueText();
                    if (value == null) {
                        warnings.add("attribute '" + key + "' is not set for the current user");
                    }
                    return new RowPolicyPreview.AttributePreview(
                            key,
                            definition == null ? key : definition.getDisplayName(),
                            definition == null ? UserAttributeType.STRING : definition.getAttributeType(),
                            value,
                            value != null);
                })
                .toList();
        return new RowPolicyPreview(rendered, attributes, List.copyOf(warnings),
                validation.formRepresentable());
    }

    /** Cascades policy cleanup when a data source is deleted. */
    @Transactional
    public void onDataSourceDeleted(String dataSourceId) {
        List<RowPolicyPO> policies = policyDAO.findByDataSourceId(dataSourceId);
        if (policies.isEmpty()) {
            return;
        }
        List<String> policyIds = policies.stream().map(RowPolicyPO::getId).toList();
        attributeRefDAO.deleteByPolicyIdIn(policyIds);
        policyDAO.deleteByDataSourceId(dataSourceId);
    }

    private RowPolicyPO requirePolicy(String dataSourceId, String policyId) {
        return policyDAO.findByDataSourceIdAndId(dataSourceId, policyId)
                .orElseThrow(() -> new DatiException(ErrorCode.ROW_POLICY_NOT_FOUND, policyId));
    }

    private String requirePredicate(String predicate) {
        String trimmed = predicate == null ? "" : predicate.trim();
        if (trimmed.isEmpty()) {
            throw new DatiException(ErrorCode.ROW_POLICY_INVALID, "predicate is required");
        }
        return trimmed;
    }

    private TargetContext requireTarget(String dataSourceId, String schema, String tableName) {
        DataSourcePO dataSource = dataSourceDAO.findById(dataSourceId)
                .orElseThrow(() -> new DatiException(ErrorCode.DS_NOT_FOUND, dataSourceId));
        if (dataSource.getType() == null || !SUPPORTED_DB_TYPES.contains(dataSource.getType())) {
            throw new DatiException(ErrorCode.ROW_POLICY_UNSUPPORTED_DIALECT, dataSource.getType());
        }
        if (tableName == null || tableName.isBlank()) {
            throw new DatiException(ErrorCode.ROW_POLICY_TABLE_INVALID, "<empty>");
        }
        String effectiveSchema = trimToNull(schema);
        if (effectiveSchema == null) {
            effectiveSchema = trimToNull(dataSource.getDefaultSchema());
        }
        if (effectiveSchema == null) {
            throw new DatiException(ErrorCode.ROW_POLICY_INVALID,
                    "cannot resolve schema for table " + tableName);
        }
        String lookupSchema = effectiveSchema;
        TableInfoPO table = tableInfoDAO
                .findFirstByDataSourceIdAndSchemaAndNameIgnoreCase(
                        dataSourceId, lookupSchema, tableName.trim())
                .filter(candidate -> !Boolean.TRUE.equals(candidate.getDeleted()))
                .orElseThrow(() -> new DatiException(ErrorCode.ROW_POLICY_TABLE_INVALID,
                        lookupSchema + "." + tableName));
        String resolvedSchema = trimToNull(table.getSchema()) != null ? table.getSchema() : lookupSchema;
        Map<String, String> columnTypes = columnInfoDAO.findByTableId(table.getId()).stream()
                .filter(column -> column.getName() != null)
                .collect(Collectors.toMap(ColumnInfoPO::getName,
                        column -> column.getColumnType() == null ? "" : column.getColumnType(),
                        (first, ignored) -> first));
        Map<String, UserAttributeDefPO> defsByKey = attributeDefDAO.findAll().stream()
                .collect(Collectors.toMap(UserAttributeDefPO::getAttributeKey, def -> def,
                        (first, ignored) -> first));
        Map<String, UserAttributeType> attributeTypes = defsByKey.entrySet().stream()
                .filter(entry -> entry.getValue().getAttributeType() != null)
                .collect(Collectors.toMap(Map.Entry::getKey,
                        entry -> entry.getValue().getAttributeType()));
        return new TargetContext(table, resolvedSchema, dataSource.getType(), columnTypes,
                defsByKey, attributeTypes);
    }

    private void replaceReferences(String policyId, Set<String> attributeKeys,
                                   Map<String, UserAttributeDefPO> defsByKey) {
        attributeRefDAO.deleteByPolicyId(policyId);
        List<RowPolicyAttributeRefPO> references = attributeKeys.stream()
                .sorted()
                .map(defsByKey::get)
                .filter(Objects::nonNull)
                .map(definition -> {
                    RowPolicyAttributeRefPO reference = new RowPolicyAttributeRefPO();
                    reference.setPolicyId(policyId);
                    reference.setAttributeId(definition.getId());
                    return reference;
                })
                .toList();
        if (!references.isEmpty()) {
            attributeRefDAO.saveAll(references);
        }
    }

    private List<String> referencedKeys(String policyId) {
        List<RowPolicyAttributeRefPO> references = attributeRefDAO.findByPolicyId(policyId);
        if (references.isEmpty()) {
            return List.of();
        }
        Map<String, String> keyById = attributeDefDAO.findAll().stream()
                .collect(Collectors.toMap(UserAttributeDefPO::getId,
                        UserAttributeDefPO::getAttributeKey, (first, ignored) -> first));
        return references.stream()
                .map(reference -> keyById.get(reference.getAttributeId()))
                .filter(Objects::nonNull)
                .sorted()
                .toList();
    }

    private static Map<String, Object> snapshot(RowPolicyPO policy, List<String> attributes) {
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("schema", policy.getSchemaName());
        snapshot.put("table", policy.getTableName());
        snapshot.put("predicate", policy.getPredicate());
        snapshot.put("enabled", policy.isEnabled());
        snapshot.put("description", policy.getDescription());
        snapshot.put("attributes", attributes);
        return snapshot;
    }

    private static String targetKey(RowPolicyPO policy) {
        return policy.getSchemaName() + "." + policy.getTableName();
    }

    private static String tableKey(String schema, String table) {
        return (schema == null ? "" : schema.trim().toLowerCase(Locale.ROOT))
                + '\u0000'
                + (table == null ? "" : table.trim().toLowerCase(Locale.ROOT));
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static Map<String, Object> systemVariables() {
        Map<String, Object> variables = new HashMap<>();
        User user = RequestContext.getUser();
        if (user != null) {
            variables.put("_user.id", user.getId());
            variables.put("_user.name", user.getName());
            variables.put("_user.display_name", user.getDisplayName());
        } else {
            variables.put("_user.id", null);
            variables.put("_user.name", null);
            variables.put("_user.display_name", null);
        }
        LocalDateTime now = LocalDateTime.now();
        variables.put("_now", now.format(SystemVariableNames.NOW_FORMATTER));
        variables.put("_date", now.toLocalDate().toString());
        return variables;
    }

    private record TargetContext(TableInfoPO table, String schema, DbType dbType,
                                 Map<String, String> columnTypes,
                                 Map<String, UserAttributeDefPO> defsByKey,
                                 Map<String, UserAttributeType> attributeTypes) {
    }
}
