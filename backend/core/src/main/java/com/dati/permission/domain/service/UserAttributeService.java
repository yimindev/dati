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
import com.dati.permission.domain.model.UserAttributeValue;
import com.dati.permission.repository.dao.RowPolicyAttributeRefDAO;
import com.dati.permission.repository.dao.UserAttributeDefDAO;
import com.dati.permission.repository.dao.UserAttributeUserDAO;
import com.dati.permission.repository.dao.UserAttributeValueDAO;
import com.dati.permission.repository.mapper.UserAttributeDefMapper;
import com.dati.permission.repository.mapper.UserAttributeValueMapper;
import com.dati.permission.repository.po.UserAttributeDefPO;
import com.dati.permission.repository.po.UserAttributeValuePO;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Attribute definitions, per-user values, and the attribute management user list. */
@Service
public class UserAttributeService {

    private static final Pattern KEY_PATTERN = Pattern.compile("^[a-z][a-z0-9_]{0,63}$");
    private static final int DISPLAY_NAME_MAX_LENGTH = 64;
    private static final int DESCRIPTION_MAX_LENGTH = 1024;
    private static final int VALUE_MAX_LENGTH = 1024;

    private final UserAttributeDefDAO defDAO;
    private final UserAttributeValueDAO valueDAO;
    private final RowPolicyAttributeRefDAO attributeRefDAO;
    private final UserAttributeUserDAO userDAO;
    private final RowPermissionAuditService auditService;
    private final PermissionService permissionService;

    public UserAttributeService(UserAttributeDefDAO defDAO,
                                UserAttributeValueDAO valueDAO,
                                RowPolicyAttributeRefDAO attributeRefDAO,
                                UserAttributeUserDAO userDAO,
                                RowPermissionAuditService auditService,
                                PermissionService permissionService) {
        this.defDAO = defDAO;
        this.valueDAO = valueDAO;
        this.attributeRefDAO = attributeRefDAO;
        this.userDAO = userDAO;
        this.auditService = auditService;
        this.permissionService = permissionService;
    }

    @Transactional(readOnly = true)
    public List<UserAttributeDefUsage> listDefs() {
        permissionService.requireAdmin();
        Map<String, Long> usageById = attributeRefDAO.countGroupedByAttributeId().stream()
                .collect(Collectors.toMap(row -> (String) row[0], row -> (Long) row[1]));
        return defDAO.findAllByOrderByAttributeKeyAsc().stream()
                .map(po -> new UserAttributeDefUsage(
                        UserAttributeDefMapper.toModel(po),
                        usageById.getOrDefault(po.getId(), 0L)))
                .toList();
    }

    @Transactional
    public String createDef(UserAttributeDef def) {
        permissionService.requireAdmin();
        validateKey(def.getKey());
        validateDisplayName(def.getDisplayName());
        validateDescription(def.getDescription());
        if (def.getType() == null) {
            throw invalid("attribute type is required");
        }
        if (defDAO.existsByAttributeKey(def.getKey())) {
            throw new DatiException(ErrorCode.ATTRIBUTE_DUPLICATE, def.getKey());
        }
        UserAttributeDefPO po = defDAO.save(UserAttributeDefMapper.toPO(def));
        auditService.record(AuditTargetType.ATTRIBUTE_DEF, po.getId(), po.getAttributeKey(),
                AuditAction.CREATE, null, snapshot(po));
        return po.getId();
    }

    /** Partial update: a null field keeps its stored value; an empty description clears it. */
    @Transactional
    public void updateDef(String id, UserAttributeDef update) {
        permissionService.requireAdmin();
        UserAttributeDefPO po = requireDef(id);
        Map<String, Object> oldValue = snapshot(po);
        if (update.getDisplayName() != null) {
            validateDisplayName(update.getDisplayName());
            po.setDisplayName(update.getDisplayName());
        }
        if (update.getDescription() != null) {
            validateDescription(update.getDescription());
            po.setDescription(update.getDescription());
        }
        po.setUpdatedBy(update.getUpdatedBy());
        defDAO.save(po);
        Map<String, Object> newValue = snapshot(po);
        if (!oldValue.equals(newValue)) {
            auditService.record(AuditTargetType.ATTRIBUTE_DEF, po.getId(), po.getAttributeKey(),
                    AuditAction.UPDATE, oldValue, newValue);
        }
    }

    @Transactional
    public void deleteDef(String id) {
        permissionService.requireAdmin();
        UserAttributeDefPO po = requireDef(id);
        long referencingPolicies = attributeRefDAO.countByAttributeId(id);
        if (referencingPolicies > 0) {
            throw new DatiException(ErrorCode.ATTRIBUTE_IN_USE, referencingPolicies);
        }
        Map<String, Object> oldValue = snapshot(po);
        valueDAO.deleteByAttributeId(id);
        defDAO.delete(po);
        auditService.record(AuditTargetType.ATTRIBUTE_DEF, id, po.getAttributeKey(),
                AuditAction.DELETE, oldValue, null);
    }

    @Transactional(readOnly = true)
    public List<UserAttributeState> listUserAttributes(String userId) {
        permissionService.requireAdmin();
        requireUser(userId);
        return resolveUserAttributes(userId);
    }

    /** Resolves a user's attributes without an admin check; used by row-policy preview and enforcement. */
    @Transactional(readOnly = true)
    public List<UserAttributeState> resolveUserAttributes(String userId) {
        Map<String, String> valueByAttributeId = valueDAO.findByUserId(userId).stream()
                .filter(value -> value.getValueText() != null)
                .collect(Collectors.toMap(UserAttributeValuePO::getAttributeId,
                        UserAttributeValuePO::getValueText));
        return defDAO.findAllByOrderByAttributeKeyAsc().stream()
                .map(po -> new UserAttributeState(
                        UserAttributeDefMapper.toModel(po),
                        valueByAttributeId.get(po.getId())))
                .toList();
    }

    /**
     * Sets the submitted values for one user. A null or blank value removes the stored row;
     * a value equal to the stored one is not written and not audited.
     */
    @Transactional
    public void setUserAttributes(String userId, Map<String, String> values) {
        permissionService.requireAdmin();
        requireUser(userId);
        if (values == null || values.isEmpty()) {
            return;
        }
        Map<String, UserAttributeDefPO> defsByKey = defDAO.findAll().stream()
                .collect(Collectors.toMap(UserAttributeDefPO::getAttributeKey, Function.identity()));
        for (Map.Entry<String, String> entry : values.entrySet()) {
            UserAttributeDefPO def = defsByKey.get(entry.getKey());
            if (def == null) {
                throw invalid("unknown attribute key: " + entry.getKey());
            }
            String normalized = normalizeValue(def.getAttributeType(), entry.getValue(), def.getAttributeKey());
            Optional<UserAttributeValuePO> existing =
                    valueDAO.findByUserIdAndAttributeId(userId, def.getId());
            if (normalized == null) {
                existing.ifPresent(po -> {
                    valueDAO.delete(po);
                    Map<String, Object> oldValue = po.getValueText() == null
                            ? null : Map.of("value", po.getValueText());
                    auditService.record(AuditTargetType.ATTRIBUTE_VALUE, userId, def.getAttributeKey(),
                            AuditAction.UPDATE, oldValue, null);
                });
                continue;
            }
            if (existing.isEmpty()) {
                UserAttributeValue value = new UserAttributeValue();
                value.setUserId(userId);
                value.setAttributeId(def.getId());
                value.setValueText(normalized);
                valueDAO.save(UserAttributeValueMapper.toPO(value));
                auditService.record(AuditTargetType.ATTRIBUTE_VALUE, userId, def.getAttributeKey(),
                        AuditAction.CREATE, null, Map.of("value", normalized));
                continue;
            }
            UserAttributeValuePO stored = existing.get();
            if (!normalized.equals(stored.getValueText())) {
                Map<String, Object> oldValue = stored.getValueText() == null
                        ? null : Map.of("value", stored.getValueText());
                stored.setValueText(normalized);
                valueDAO.save(stored);
                auditService.record(AuditTargetType.ATTRIBUTE_VALUE, userId, def.getAttributeKey(),
                        AuditAction.UPDATE, oldValue, Map.of("value", normalized));
            }
        }
    }

    @Transactional(readOnly = true)
    public Page<UserAttributeUserSummary> listUsers(PageReq pageReq, String keyword, String missingAttribute) {
        permissionService.requireAdmin();
        String normalizedKeyword = keyword == null ? "" : keyword.trim();
        Pageable pageable = pageReq.toPageRequest();
        Page<UserPO> users;
        if (missingAttribute == null || missingAttribute.isBlank()) {
            users = userDAO.searchByKeyword(normalizedKeyword, pageable);
        } else {
            String key = missingAttribute.trim();
            UserAttributeDefPO def = defDAO.findByAttributeKey(key)
                    .orElseThrow(() -> invalid("unknown attribute key: " + key));
            users = userDAO.searchByKeywordExcludingAttribute(normalizedKeyword, def.getId(), pageable);
        }
        Map<String, Set<String>> setKeysByUser = setAttributeKeys(users.getContent());
        return users.map(user -> new UserAttributeUserSummary(
                user.getId(), user.getName(), user.getDisplayName(),
                setKeysByUser.getOrDefault(user.getId(), Set.of())));
    }

    private Map<String, Set<String>> setAttributeKeys(List<UserPO> users) {
        List<String> userIds = users.stream().map(UserPO::getId).toList();
        if (userIds.isEmpty()) {
            return Map.of();
        }
        Map<String, String> keyById = defDAO.findAll().stream()
                .collect(Collectors.toMap(UserAttributeDefPO::getId, UserAttributeDefPO::getAttributeKey));
        Map<String, Set<String>> result = new LinkedHashMap<>();
        for (UserAttributeValuePO value : valueDAO.findByUserIdIn(userIds)) {
            String key = keyById.get(value.getAttributeId());
            if (key == null || value.getValueText() == null) {
                continue;
            }
            result.computeIfAbsent(value.getUserId(), ignored -> new LinkedHashSet<>()).add(key);
        }
        return result;
    }

    private UserAttributeDefPO requireDef(String id) {
        return defDAO.findById(id)
                .orElseThrow(() -> new DatiException(ErrorCode.ATTRIBUTE_NOT_FOUND, id));
    }

    private void requireUser(String userId) {
        if (userId == null || !userDAO.existsById(userId)) {
            throw new DatiException(ErrorCode.ATTRIBUTE_USER_NOT_FOUND, userId);
        }
    }

    private static void validateKey(String key) {
        if (key == null || !KEY_PATTERN.matcher(key).matches()) {
            throw invalid("key must match " + KEY_PATTERN.pattern());
        }
    }

    private static void validateDisplayName(String displayName) {
        if (displayName == null || displayName.isBlank()) {
            throw invalid("display name is required");
        }
        if (displayName.length() > DISPLAY_NAME_MAX_LENGTH) {
            throw invalid("display name exceeds " + DISPLAY_NAME_MAX_LENGTH + " characters");
        }
    }

    private static void validateDescription(String description) {
        if (description != null && description.length() > DESCRIPTION_MAX_LENGTH) {
            throw invalid("description exceeds " + DESCRIPTION_MAX_LENGTH + " characters");
        }
    }

    /** Returns null when the input clears the attribute; otherwise the canonical stored form. */
    private static String normalizeValue(UserAttributeType type, String raw, String key) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.length() > VALUE_MAX_LENGTH) {
            throw invalid("value of attribute '" + key + "' exceeds " + VALUE_MAX_LENGTH + " characters");
        }
        if (type == UserAttributeType.STRING && trimmed.chars().anyMatch(Character::isISOControl)) {
            throw invalid("value of attribute '" + key + "' contains control characters");
        }
        return switch (type) {
            case STRING -> trimmed;
            case NUMBER -> normalizeNumber(trimmed, key);
            case BOOLEAN -> normalizeBoolean(trimmed, key);
        };
    }

    private static String normalizeNumber(String raw, String key) {
        try {
            return new BigDecimal(raw).stripTrailingZeros().toPlainString();
        } catch (NumberFormatException e) {
            throw invalid("attribute '" + key + "' expects a number but got: " + raw);
        }
    }

    private static String normalizeBoolean(String raw, String key) {
        if ("true".equalsIgnoreCase(raw)) {
            return "true";
        }
        if ("false".equalsIgnoreCase(raw)) {
            return "false";
        }
        throw invalid("attribute '" + key + "' expects true or false but got: " + raw);
    }

    private static Map<String, Object> snapshot(UserAttributeDefPO po) {
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("key", po.getAttributeKey());
        snapshot.put("display_name", po.getDisplayName());
        snapshot.put("type", po.getAttributeType() == null ? null : po.getAttributeType().name());
        snapshot.put("description", po.getDescription());
        return snapshot;
    }

    private static DatiException invalid(String reason) {
        return new DatiException(ErrorCode.ATTRIBUTE_INVALID, reason);
    }
}
