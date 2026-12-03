package com.dati.permission.repository.dao;

import com.dati.auth.repository.po.UserPO;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** User paging for the attribute management pages, including the "missing attribute" filter. */
public interface UserAttributeUserDAO extends JpaRepository<UserPO, String> {

    @Query("""
            SELECT u FROM UserPO u
            WHERE lower(u.name) LIKE lower(concat('%', :keyword, '%'))
               OR lower(u.displayName) LIKE lower(concat('%', :keyword, '%'))
            """)
    Page<UserPO> searchByKeyword(@Param("keyword") String keyword, Pageable pageable);

    @Query("""
            SELECT u FROM UserPO u
            WHERE (lower(u.name) LIKE lower(concat('%', :keyword, '%'))
                   OR lower(u.displayName) LIKE lower(concat('%', :keyword, '%')))
              AND NOT EXISTS (
                    SELECT v.id FROM UserAttributeValuePO v
                    WHERE v.userId = u.id AND v.attributeId = :attributeId)
            """)
    Page<UserPO> searchByKeywordExcludingAttribute(@Param("keyword") String keyword,
                                                   @Param("attributeId") String attributeId,
                                                   Pageable pageable);
}
