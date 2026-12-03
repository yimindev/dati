package com.dati.permission.repository;

import com.dati.permission.domain.model.AuditAction;
import com.dati.permission.domain.model.AuditTargetType;
import com.dati.permission.domain.model.UserAttributeType;
import com.dati.permission.repository.dao.RowPermissionAuditLogDAO;
import com.dati.permission.repository.dao.RowPolicyAttributeRefDAO;
import com.dati.permission.repository.dao.UserAttributeDefDAO;
import com.dati.permission.repository.dao.UserAttributeValueDAO;
import com.dati.permission.repository.po.RowPermissionAuditLogPO;
import com.dati.permission.repository.po.RowPolicyAttributeRefPO;
import com.dati.permission.repository.po.UserAttributeDefPO;
import com.dati.permission.repository.po.UserAttributeValuePO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

@DataJpaTest
@ActiveProfiles("test")
@DisplayName("User attribute repository tests")
class UserAttributeRepositoryTest {

    @Autowired
    private UserAttributeDefDAO defDAO;

    @Autowired
    private UserAttributeValueDAO valueDAO;

    @Autowired
    private RowPolicyAttributeRefDAO attributeRefDAO;

    @Autowired
    private RowPermissionAuditLogDAO auditLogDAO;

    private UserAttributeDefPO def(String key) {
        UserAttributeDefPO po = new UserAttributeDefPO();
        po.setAttributeKey(key);
        po.setDisplayName(key.toUpperCase());
        po.setAttributeType(UserAttributeType.STRING);
        return po;
    }

    private UserAttributeValuePO value(String userId, String attributeId, String text) {
        UserAttributeValuePO po = new UserAttributeValuePO();
        po.setUserId(userId);
        po.setAttributeId(attributeId);
        po.setValueText(text);
        return po;
    }

    @Test
    @DisplayName("attribute key is unique")
    void attributeKeyIsUnique() {
        defDAO.saveAndFlush(def("org"));
        assertThrows(DataIntegrityViolationException.class,
                () -> defDAO.saveAndFlush(def("org")));
    }

    @Test
    @DisplayName("definitions are ordered by key")
    void definitionsOrderedByKey() {
        defDAO.save(def("level"));
        defDAO.save(def("org"));
        List<UserAttributeDefPO> defs = defDAO.findAllByOrderByAttributeKeyAsc();
        assertThat(defs).extracting(UserAttributeDefPO::getAttributeKey)
                .containsExactly("level", "org");
    }

    @Test
    @DisplayName("one value per user and attribute")
    void valueIsUniquePerUserAndAttribute() {
        UserAttributeDefPO org = defDAO.saveAndFlush(def("org"));
        valueDAO.saveAndFlush(value("u-1", org.getId(), "acme"));
        assertThrows(DataIntegrityViolationException.class,
                () -> valueDAO.saveAndFlush(value("u-1", org.getId(), "other")));
    }

    @Test
    @DisplayName("values can be loaded for a batch of users")
    void valuesLoadedForUserBatch() {
        UserAttributeDefPO org = defDAO.saveAndFlush(def("org"));
        valueDAO.save(value("u-1", org.getId(), "acme"));
        valueDAO.save(value("u-2", org.getId(), "beta"));
        valueDAO.save(value("u-3", org.getId(), "gamma"));

        List<UserAttributeValuePO> values = valueDAO.findByUserIdIn(List.of("u-1", "u-2"));
        assertThat(values).extracting(UserAttributeValuePO::getUserId)
                .containsExactlyInAnyOrder("u-1", "u-2");
    }

    @Test
    @DisplayName("attribute references are unique per policy")
    void attributeReferencesAreUnique() {
        attributeRefDAO.saveAndFlush(ref("p-1", "a-1"));
        assertThrows(DataIntegrityViolationException.class,
                () -> attributeRefDAO.saveAndFlush(ref("p-1", "a-1")));
    }

    @Test
    @DisplayName("attribute references are grouped by attribute")
    void attributeReferencesGroupedByAttribute() {
        attributeRefDAO.saveAndFlush(ref("p-1", "a-1"));
        attributeRefDAO.saveAndFlush(ref("p-2", "a-1"));
        attributeRefDAO.saveAndFlush(ref("p-3", "a-2"));

        List<Object[]> counts = attributeRefDAO.countGroupedByAttributeId();
        assertThat(counts).hasSize(2);
        Map<String, Long> byAttribute = counts.stream()
                .collect(java.util.stream.Collectors.toMap(row -> (String) row[0], row -> (Long) row[1]));
        assertThat(byAttribute).containsEntry("a-1", 2L).containsEntry("a-2", 1L);
    }

    private static RowPolicyAttributeRefPO ref(String policyId, String attributeId) {
        RowPolicyAttributeRefPO po = new RowPolicyAttributeRefPO();
        po.setPolicyId(policyId);
        po.setAttributeId(attributeId);
        return po;
    }

    @Test
    @DisplayName("audit entries are append-only and queryable by target")
    void auditEntriesQueryable() {
        RowPermissionAuditLogPO log = new RowPermissionAuditLogPO();
        log.setTargetType(AuditTargetType.ATTRIBUTE_DEF);
        log.setTargetId("a-1");
        log.setTargetKey("org");
        log.setAction(AuditAction.CREATE);
        log.setNewValue("{\"key\":\"org\"}");
        log.setOperatorId("u-1");
        log.setOperatorName("admin");
        auditLogDAO.saveAndFlush(log);

        List<RowPermissionAuditLogPO> logs = auditLogDAO
                .findByTargetTypeAndTargetIdOrderByCreatedAtAsc(AuditTargetType.ATTRIBUTE_DEF, "a-1");
        assertThat(logs).hasSize(1);
        assertThat(logs.getFirst().getAction()).isEqualTo(AuditAction.CREATE);
        assertThat(logs.getFirst().getCreatedAt()).isNotNull();
    }
}
