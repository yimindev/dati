package com.dati.permission.repository;

import com.dati.permission.repository.dao.RowPolicyAttributeRefDAO;
import com.dati.permission.repository.dao.RowPolicyDAO;
import com.dati.permission.repository.po.RowPolicyAttributeRefPO;
import com.dati.permission.repository.po.RowPolicyPO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

@DataJpaTest
@ActiveProfiles("test")
@DisplayName("Row policy repository tests")
class RowPolicyRepositoryTest {

    @Autowired
    private RowPolicyDAO policyDAO;

    @Autowired
    private RowPolicyAttributeRefDAO attributeRefDAO;

    @Test
    @DisplayName("one policy per data source schema and table")
    void onePolicyPerTable() {
        policyDAO.saveAndFlush(policy("ds-1", "sales", "orders"));

        assertThrows(DataIntegrityViolationException.class,
                () -> policyDAO.saveAndFlush(policy("ds-1", "sales", "orders")));
    }

    @Test
    @DisplayName("policy lookup ignores identifier case")
    void lookupIgnoresCase() {
        policyDAO.saveAndFlush(policy("ds-1", "sales", "Orders"));

        assertThat(policyDAO.findFirstByDataSourceIdAndSchemaNameIgnoreCaseAndTableNameIgnoreCase(
                "ds-1", "SALES", "orders")).isPresent();
    }

    @Test
    @DisplayName("policies are ordered by schema and table")
    void policiesOrderedBySchemaAndTable() {
        policyDAO.save(policy("ds-1", "sales", "orders"));
        policyDAO.save(policy("ds-1", "public", "customers"));

        List<RowPolicyPO> policies =
                policyDAO.findByDataSourceIdOrderBySchemaNameAscTableNameAsc("ds-1");

        assertThat(policies).extracting(RowPolicyPO::getSchemaName)
                .containsExactly("public", "sales");
    }

    @Test
    @DisplayName("data source deletion removes all its policies")
    void deleteByDataSource() {
        policyDAO.save(policy("ds-1", "sales", "orders"));
        policyDAO.save(policy("ds-1", "sales", "customers"));
        policyDAO.save(policy("ds-2", "sales", "orders"));

        policyDAO.deleteByDataSourceId("ds-1");
        policyDAO.flush();

        assertThat(policyDAO.findByDataSourceId("ds-1")).isEmpty();
        assertThat(policyDAO.findByDataSourceId("ds-2")).hasSize(1);
    }

    @Test
    @DisplayName("attribute references are unique per policy and attribute")
    void attributeReferencesAreUnique() {
        attributeRefDAO.saveAndFlush(reference("p1", "a1"));

        assertThrows(DataIntegrityViolationException.class,
                () -> attributeRefDAO.saveAndFlush(reference("p1", "a1")));
    }

    @Test
    @DisplayName("attribute references are listed and deleted by policy ids")
    void referencesByPolicyIds() {
        attributeRefDAO.save(reference("p1", "a1"));
        attributeRefDAO.save(reference("p1", "a2"));
        attributeRefDAO.save(reference("p2", "a1"));

        assertThat(attributeRefDAO.findByPolicyIdIn(List.of("p1", "p2"))).hasSize(3);

        attributeRefDAO.deleteByPolicyIdIn(List.of("p1"));
        attributeRefDAO.flush();

        assertThat(attributeRefDAO.findByPolicyIdIn(List.of("p1", "p2"))).hasSize(1);
    }

    private static RowPolicyPO policy(String dataSourceId, String schema, String table) {
        RowPolicyPO po = new RowPolicyPO();
        po.setDataSourceId(dataSourceId);
        po.setSchemaName(schema);
        po.setTableName(table);
        po.setPredicate("1 = 1");
        po.setEnabled(true);
        return po;
    }

    private static RowPolicyAttributeRefPO reference(String policyId, String attributeId) {
        RowPolicyAttributeRefPO po = new RowPolicyAttributeRefPO();
        po.setPolicyId(policyId);
        po.setAttributeId(attributeId);
        return po;
    }
}
