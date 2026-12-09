package com.dati.auth.oidc;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OidcClientsTest {

    @ParameterizedTest
    @ValueSource(strings = {"state", "nonce", "redirect_uri", "code_challenge", "request_uri", "client_secret"})
    void rejectsReservedParametersBeforeDiscovery(String parameter) {
        String json = "{\"%s\":\"example-value\"}".formatted(parameter);

        assertThatThrownBy(() -> new OidcClients(properties(json)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("reserved parameter " + parameter)
                .hasMessageNotContaining("example-value");
    }

    @ParameterizedTest
    @ValueSource(strings = {"[]", "{\"prompt\":false}", "{\"bad key\":\"value\"}",
            "{\"prompt\":\"login\",\"prompt\":\"none\"}", "{}{}", "{"})
    void rejectsMalformedExtensionSettingsBeforeDiscovery(String json) {
        assertThatThrownBy(() -> new OidcClients(properties(json)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("oidc-extend-params");
    }

    private static OidcClients.Properties properties(String json) {
        var provider = new OidcClients.Provider("https://invalid.example", "client", "mock-secret",
                "https://dati.example/auth/test/callback", "OIDC", json);
        return new OidcClients.Properties(true, Map.of("test", provider));
    }
}
