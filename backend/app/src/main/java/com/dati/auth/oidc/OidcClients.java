package com.dati.auth.oidc;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.registration.ClientRegistrations;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.oidc.OidcScopes;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

final class OidcClients implements ClientRegistrationRepository {

    private static final ObjectReader EXTENSION_READER = new ObjectMapper().reader()
            .with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY, DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private static final Set<String> RESERVED_PARAMETERS = Set.of(
            "client_id", "redirect_uri", "response_type", "response_mode", "scope", "state", "nonce",
            "code_challenge", "code_challenge_method", "code_verifier", "code", "grant_type", "request", "request_uri",
            "client_secret", "client_assertion", "client_assertion_type", "access_token", "refresh_token", "id_token");

    private final Map<String, ClientRegistration> registrations = new TreeMap<>();
    private final Map<String, Map<String, String>> extensionParameters = new TreeMap<>();

    OidcClients(Properties properties) {
        if (properties.enabled()) {
            properties.providers().forEach(this::register);
        }
    }

    @Override
    public ClientRegistration findByRegistrationId(String id) {
        return registrations.get(id);
    }

    boolean enabled() {
        return !registrations.isEmpty();
    }

    List<ProviderView> providers() {
        return registrations.values().stream()
                .map(registration -> new ProviderView(registration.getRegistrationId(), registration.getClientName()))
                .toList();
    }

    Map<String, String> extensionParameters(String id) {
        return extensionParameters.getOrDefault(id, Map.of());
    }

    private void register(String id, Provider provider) {
        if (!id.matches("[a-z0-9][a-z0-9-]{0,62}")) {
            throw new IllegalStateException("OIDC provider IDs must use lowercase letters, digits and hyphens");
        }
        if (!StringUtils.hasText(provider.clientId()) || !StringUtils.hasText(provider.clientSecret())) {
            throw invalid(id, "client ID and client secret are required");
        }
        validateUri(id, provider.issuerUri(), null);
        validateUri(id, provider.redirectUri(), "/auth/" + id + "/callback");
        Map<String, String> extensions = parseExtensions(id, provider.oidcExtendParams());

        ClientRegistration registration;
        try {
            registration = ClientRegistrations.fromOidcIssuerLocation(provider.issuerUri())
                    .registrationId(id)
                    .clientId(provider.clientId())
                    .clientSecret(provider.clientSecret())
                    .clientName(StringUtils.hasText(provider.displayName()) ? provider.displayName() : id)
                    .redirectUri(provider.redirectUri())
                    .scope(OidcScopes.OPENID, OidcScopes.PROFILE)
                    .clientSettings(ClientRegistration.ClientSettings.builder().requireProofKey(true).build())
                    .build();
        } catch (RuntimeException ex) {
            throw invalid(id, "OIDC discovery or registration failed; check issuer reachability and metadata");
        }
        if (ClientAuthenticationMethod.NONE.equals(registration.getClientAuthenticationMethod())
                || !StringUtils.hasText(registration.getProviderDetails().getUserInfoEndpoint().getUri())
                || !StringUtils.hasText(registration.getProviderDetails().getJwkSetUri())) {
            throw invalid(id, "discovery must advertise client authentication, UserInfo and JWKS");
        }
        registrations.put(id, registration);
        extensionParameters.put(id, extensions);
    }

    private static Map<String, String> parseExtensions(String id, String configured) {
        if (!StringUtils.hasText(configured)) {
            return Map.of();
        }
        JsonNode json;
        try {
            json = EXTENSION_READER.readTree(configured);
        } catch (JsonProcessingException ex) {
            throw invalid(id, "oidc-extend-params must be a JSON object with unique parameter names");
        }
        if (json == null || !json.isObject()) {
            throw invalid(id, "oidc-extend-params must be a JSON object");
        }
        Map<String, String> extensions = new TreeMap<>();
        for (var entry : json.properties()) {
            String name = entry.getKey();
            if (!name.matches("[A-Za-z0-9_.-]+") || !entry.getValue().isTextual()) {
                throw invalid(id, "oidc-extend-params requires valid parameter names and string values");
            }
            if (RESERVED_PARAMETERS.contains(name.toLowerCase(Locale.ROOT))) {
                throw invalid(id, "oidc-extend-params contains the reserved parameter " + name);
            }
            extensions.put(name, entry.getValue().textValue());
        }
        return Map.copyOf(extensions);
    }

    private static void validateUri(String id, String value, String callbackPath) {
        URI uri = null;
        if (value != null) {
            try {
                uri = URI.create(value);
            } catch (IllegalArgumentException ignored) {
                // The configuration error identifies the property without echoing its value.
            }
        }
        if (uri == null || uri.getHost() == null || uri.getUserInfo() != null || uri.getRawQuery() != null
                || uri.getFragment() != null || !("https".equals(uri.getScheme()) || "http".equals(uri.getScheme()))
                || callbackPath != null && !callbackPath.equals(uri.getRawPath())) {
            throw invalid(id, callbackPath == null ? "issuer URI must be an absolute HTTP(S) URL"
                    : "redirect URI must be an absolute HTTP(S) URL with path " + callbackPath);
        }
    }

    private static IllegalStateException invalid(String id, String reason) {
        return new IllegalStateException("Invalid configuration for OIDC provider " + id + ": " + reason);
    }

    record ProviderView(String id, String displayName) { }

    @ConfigurationProperties("auth.oidc")
    record Properties(boolean enabled, Map<String, Provider> providers) { }

    record Provider(String issuerUri, String clientId, String clientSecret, String redirectUri,
                    String displayName, String oidcExtendParams) {
        @Override
        public String toString() {
            return "OIDC provider configuration";
        }
    }
}
