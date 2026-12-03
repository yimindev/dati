package com.dati.permission.repository.dao;

import com.dati.permission.repository.po.RowPolicyPO;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface RowPolicyDAO extends JpaRepository<RowPolicyPO, String> {

    List<RowPolicyPO> findByDataSourceIdOrderBySchemaNameAscTableNameAsc(String dataSourceId);

    List<RowPolicyPO> findByDataSourceId(String dataSourceId);

    List<RowPolicyPO> findByDataSourceIdAndEnabledTrue(String dataSourceId);

    Optional<RowPolicyPO> findByDataSourceIdAndId(String dataSourceId, String id);

    Optional<RowPolicyPO> findFirstByDataSourceIdAndSchemaNameIgnoreCaseAndTableNameIgnoreCase(
            String dataSourceId, String schemaName, String tableName);

    void deleteByDataSourceId(String dataSourceId);
}
