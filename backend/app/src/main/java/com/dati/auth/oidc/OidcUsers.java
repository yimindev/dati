package com.dati.auth.oidc;

import com.dati.auth.authentication.User;
import com.dati.auth.repository.dao.UserRepository;
import com.dati.auth.repository.mapper.UserMapper;
import com.dati.auth.repository.po.UserPO;
import com.dati.common.HashUtils;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.UUID;

@Service
final class OidcUsers {

    private final UserRepository users;

    OidcUsers(UserRepository users) {
        this.users = users;
    }

    User resolve(String issuer, OidcUser principal) {
        String subject = principal.getIdToken().getSubject();
        if (!StringUtils.hasText(subject) || principal.getUserInfo() == null) {
            throw new IllegalArgumentException("OIDC identity is incomplete");
        }
        String identity = HashUtils.sha256Hex(issuer + '\0' + subject);
        return UserMapper.toUser(users.findByOidcIdentity(identity).orElseGet(() -> create(identity, principal)));
    }

    private UserPO create(String identity, OidcUser principal) {
        UserPO user = new UserPO();
        user.setOidcIdentity(identity);
        user.setName("oidc-" + UUID.randomUUID());
        user.setPassword("!");
        String name = principal.getUserInfo().getFullName();
        if (StringUtils.hasText(name)) {
            int end = Math.min(name.length(), 64);
            if (Character.isHighSurrogate(name.charAt(end - 1))) {
                end--;
            }
            user.setDisplayName(name.substring(0, end));
        }
        try {
            return users.saveAndFlush(user);
        } catch (DataIntegrityViolationException ex) {
            return users.findByOidcIdentity(identity).orElseThrow(() -> ex);
        }
    }
}
