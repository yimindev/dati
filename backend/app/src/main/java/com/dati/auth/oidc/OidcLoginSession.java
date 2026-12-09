package com.dati.auth.oidc;

import com.dati.auth.authentication.User;
import com.dati.auth.domain.service.JwtTokenHelper;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.stereotype.Component;
import org.springframework.web.util.WebUtils;

import java.io.Serializable;
import java.time.Duration;
import java.time.Instant;

@Component
final class OidcLoginSession {

    static final String CALLBACK_ERROR = "callback";
    static final String DENIED = "denied";
    static final String TOKEN_ERROR = "token";
    static final String USER_INFO_ERROR = "userinfo";
    private static final Logger LOG = LoggerFactory.getLogger(OidcLoginSession.class);
    private static final String HANDOFF = OidcLoginSession.class.getName() + ".HANDOFF";
    private static final Duration HANDOFF_TTL = Duration.ofMinutes(1);

    private final OidcClients clients;
    private final OidcUsers users;
    private final JwtTokenHelper jwt;

    OidcLoginSession(OidcClients clients, OidcUsers users, JwtTokenHelper jwt) {
        this.clients = clients;
        this.users = users;
        this.jwt = jwt;
    }

    void success(HttpServletRequest request, HttpServletResponse response, Authentication authentication) {
        try {
            OAuth2AuthenticationToken login = (OAuth2AuthenticationToken) authentication;
            OidcUser principal = (OidcUser) login.getPrincipal();
            String issuer = clients.findByRegistrationId(login.getAuthorizedClientRegistrationId())
                    .getProviderDetails().getIssuerUri();
            User user = users.resolve(issuer, principal);
            request.getSession().setAttribute(HANDOFF, new Handoff(jwt.generateToken(user), Instant.now().plus(HANDOFF_TTL)));
            redirect(request, response, "success");
        } catch (RuntimeException ex) {
            LOG.warn("Unable to establish a DatI login for the OIDC identity");
            redirect(request, response, "account");
        }
    }

    void failed(HttpServletRequest request, HttpServletResponse response, AuthenticationException exception) {
        String reason = exception instanceof OAuth2AuthenticationException oauth ? oauth.getError().getErrorCode() : "";
        String outcome = switch (reason) {
            case DENIED, TOKEN_ERROR, USER_INFO_ERROR -> reason;
            default -> CALLBACK_ERROR;
        };
        if (TOKEN_ERROR.equals(outcome) || USER_INFO_ERROR.equals(outcome)) {
            LOG.warn("OIDC login failed at the {} endpoint", outcome);
        }
        redirect(request, response, outcome);
    }

    String consume(HttpServletRequest request) {
        var session = request.getSession(false);
        if (session != null) {
            synchronized (WebUtils.getSessionMutex(session)) {
                Object handoff = session.getAttribute(HANDOFF);
                session.removeAttribute(HANDOFF);
                if (handoff instanceof Handoff login && login.expiresAt().isAfter(Instant.now())) {
                    return login.token();
                }
            }
        }
        throw new DatiException(ErrorCode.AUTH_TOKEN_REQUIRED);
    }

    static void clear(HttpServletRequest request) {
        var session = request.getSession(false);
        if (session != null) {
            session.removeAttribute(HANDOFF);
        }
    }

    static OAuth2AuthenticationException failure(String outcome) {
        return new OAuth2AuthenticationException(new OAuth2Error(outcome));
    }

    private static void redirect(HttpServletRequest request, HttpServletResponse response, String outcome) {
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("Referrer-Policy", "no-referrer");
        response.setHeader("Location", request.getContextPath() + "/login?oidc=" + outcome);
        response.setStatus(HttpServletResponse.SC_SEE_OTHER);
    }

    private record Handoff(String token, Instant expiresAt) implements Serializable {
        @Override
        public String toString() {
            return "OIDC login handoff";
        }
    }
}
