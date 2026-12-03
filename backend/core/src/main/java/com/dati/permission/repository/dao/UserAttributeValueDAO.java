package com.dati.permission.repository.dao;

import com.dati.permission.repository.po.UserAttributeValuePO;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface UserAttributeValueDAO extends JpaRepository<UserAttributeValuePO, String> {

    List<UserAttributeValuePO> findByUserId(String userId);

    List<UserAttributeValuePO> findByUserIdIn(Collection<String> userIds);

    Optional<UserAttributeValuePO> findByUserIdAndAttributeId(String userId, String attributeId);

    void deleteByAttributeId(String attributeId);

    void deleteByUserId(String userId);
}
