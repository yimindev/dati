package com.dati.auth.oidc;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.oauth2.client.web.AuthorizationRequestRepository;
import org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.client.web.HttpSessionOAuth2AuthorizationRequestRepository;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.util.StringUtils;
import org.springframework.web.util.WebUtils;

import static org.springframework.http.HttpMethod.GET;

final class OidcAuthorizationRequests implements OAuth2AuthorizationRequestResolver,
        AuthorizationRequestRepository<OAuth2AuthorizationRequest> {

    static final String CALLBACK = "/auth/{provider}/callback";
    private static final String PROVIDER = "provider";
    private static final PathPatternRequestMatcher LOGIN_MATCHER =
            PathPatternRequestMatcher.withDefaults().matcher(GET, "/auth/{provider}/login");
    private static final PathPatternRequestMatcher CALLBACK_MATCHER =
            PathPatternRequestMatcher.withDefaults().matcher(GET, CALLBACK);

    private final OidcClients clients;
    private final DefaultOAuth2AuthorizationRequestResolver resolver;
    private final HttpSessionOAuth2AuthorizationRequestRepository repository =
            new HttpSessionOAuth2AuthorizationRequestRepository();

    OidcAuthorizationRequests(OidcClients clients) {
        this.clients = clients;
        resolver = new DefaultOAuth2AuthorizationRequestResolver(clients, "/auth");
        resolver.setAuthorizationRequestCustomizer(builder -> builder.attributes(attributes ->
                builder.additionalParameters(parameters -> parameters.putAll(clients.extensionParameters(
                        (String) attributes.get(OAuth2ParameterNames.REGISTRATION_ID))))));
    }

    static boolean matches(HttpServletRequest request) {
        return LOGIN_MATCHER.matches(request) || CALLBACK_MATCHER.matches(request);
    }

    @Override
    public OAuth2AuthorizationRequest resolve(HttpServletRequest request) {
        return resolve(request, LOGIN_MATCHER.matcher(request).getVariables().get(PROVIDER));
    }

    @Override
    public OAuth2AuthorizationRequest resolve(HttpServletRequest request, String id) {
        return id != null && clients.findByRegistrationId(id) != null ? resolver.resolve(request, id) : null;
    }

    @Override
    public OAuth2AuthorizationRequest loadAuthorizationRequest(HttpServletRequest request) {
        return repository.loadAuthorizationRequest(request);
    }

    @Override
    public void saveAuthorizationRequest(OAuth2AuthorizationRequest authorization,
                                         HttpServletRequest request, HttpServletResponse response) {
        repository.saveAuthorizationRequest(authorization, request, response);
        OidcLoginSession.clear(request);
    }

    @Override
    public OAuth2AuthorizationRequest removeAuthorizationRequest(HttpServletRequest request,
                                                                HttpServletResponse response) {
        var session = request.getSession(false);
        if (session == null) {
            return null;
        }
        synchronized (WebUtils.getSessionMutex(session)) {
            OAuth2AuthorizationRequest authorization = loadAuthorizationRequest(request);
            if (authorization == null) {
                return null;
            }
            String id = CALLBACK_MATCHER.matcher(request).getVariables().get(PROVIDER);
            if (!authorization.getAttribute(OAuth2ParameterNames.REGISTRATION_ID).equals(id)) {
                return null;
            }

            String[] states = request.getParameterValues(OAuth2ParameterNames.STATE);
            String[] codes = request.getParameterValues(OAuth2ParameterNames.CODE);
            String[] errors = request.getParameterValues(OAuth2ParameterNames.ERROR);
            if (!singleValue(states) || !(singleValue(codes) && errors == null
                    || singleValue(errors) && codes == null)) {
                throw OidcLoginSession.failure(OidcLoginSession.CALLBACK_ERROR);
            }
            repository.removeAuthorizationRequest(request, response);
            if (errors != null) {
                throw OidcLoginSession.failure(OAuth2ErrorCodes.ACCESS_DENIED.equals(errors[0])
                        ? OidcLoginSession.DENIED : OidcLoginSession.CALLBACK_ERROR);
            }
            return authorization;
        }
    }

    private static boolean singleValue(String[] values) {
        return values != null && values.length == 1 && StringUtils.hasText(values[0]);
    }
}
