package com.dati.permission.repository.dao;

import com.dati.permission.repository.po.RowPolicyAttributeRefPO;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;

public interface RowPolicyAttributeRefDAO extends JpaRepository<RowPolicyAttributeRefPO, String> {

    long countByAttributeId(String attributeId);

    boolean existsByAttributeId(String attributeId);

    List<RowPolicyAttributeRefPO> findByPolicyId(String policyId);

    List<RowPolicyAttributeRefPO> findByPolicyIdIn(Collection<String> policyIds);

    void deleteByPolicyId(String policyId);

    void deleteByPolicyIdIn(Collection<String> policyIds);

    void deleteByAttributeId(String attributeId);

    @Query("select r.attributeId, count(r) from RowPolicyAttributeRefPO r group by r.attributeId")
    List<Object[]> countGroupedByAttributeId();
}
