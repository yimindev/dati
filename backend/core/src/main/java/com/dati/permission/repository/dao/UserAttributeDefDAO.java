package com.dati.permission.repository.dao;

import com.dati.permission.repository.po.UserAttributeDefPO;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface UserAttributeDefDAO extends JpaRepository<UserAttributeDefPO, String> {

    Optional<UserAttributeDefPO> findByAttributeKey(String attributeKey);

    boolean existsByAttributeKey(String attributeKey);

    List<UserAttributeDefPO> findAllByOrderByAttributeKeyAsc();
}
