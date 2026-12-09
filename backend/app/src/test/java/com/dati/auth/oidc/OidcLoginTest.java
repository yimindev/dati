package com.dati.auth.oidc;

import com.dati.auth.repository.dao.UserRepository;
import com.dati.common.HashUtils;
import com.dati.semantic.repository.dao.SemanticSearchDAO;
import com.jayway.jsonpath.JsonPath;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.util.UriComponentsBuilder;
import org.springframework.web.util.UriUtils;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "auth.oidc.enabled=true")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@ExtendWith(OutputCaptureExtension.class)
class OidcLoginTest {

    private static final String CALLBACK = "/auth/oidc/callback";
    private static final String EXCHANGE = "/v1/public/auth/oidc/exchange";
    private static final KeyPair KEYS = keys();
    private static final HttpServer PROVIDER = provider();
    private static final String ISSUER = "http://127.0.0.1:" + PROVIDER.getAddress().getPort();
    private static final AtomicInteger TOKEN_REQUESTS = new AtomicInteger();
    private static final AtomicInteger USER_INFO_REQUESTS = new AtomicInteger();
    private static final String CLIENT_SECRET = "mock-client-credential";
    private static final String ACCESS_TOKEN = "mock-provider-access";

    private static volatile String nonce;
    private static volatile String subject;
    private static volatile String challenge;

    @Autowired
    private MockMvc mvc;

    @Autowired
    private UserRepository users;

    @MockitoBean
    private SemanticSearchDAO semanticSearchDAO;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        for (String id : new String[] {"oidc", "other"}) {
            String prefix = "auth.oidc.providers." + id + ".";
            registry.add(prefix + "issuer-uri", () -> ISSUER);
            registry.add(prefix + "client-id", () -> "dati-test-client");
            registry.add(prefix + "client-secret", () -> CLIENT_SECRET);
            registry.add(prefix + "redirect-uri", () -> "http://localhost/auth/" + id + "/callback");
        }
        registry.add("OIDC_EXTEND_PARAMS", () -> """
                {"provider_hint":"dingtalk","login_hint":"a+b & team"}
                """);
    }

    @BeforeEach
    void resetProvider() {
        subject = UUID.randomUUID().toString();
        TOKEN_REQUESTS.set(0);
        USER_INFO_REQUESTS.set(0);
    }

    @AfterAll
    static void stopProvider() {
        PROVIDER.stop(0);
    }

    @Test
    void provisionsAndReusesUserAndExchangesForDatIJwtOnlyOnce(CapturedOutput output) throws Exception {
        mvc.perform(get("/v1/public/auth/oidc/providers"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value("oidc"))
                .andExpect(jsonPath("$[0].client_secret").doesNotExist());

        long originalUsers = users.count();
        Login first = start("oidc");
        String sessionId = first.session().getId();
        callback(first, CALLBACK, "ok", first.state()).andExpect(redirectedUrl("/login?oidc=success"));
        assertThat(first.session().getId()).isNotEqualTo(sessionId);

        mvc.perform(get("/v1/auth/me").session(first.session())).andExpect(status().isUnauthorized());
        mvc.perform(post(EXCHANGE).session(first.session())).andExpect(status().isNotFound());
        String localToken = exchange(first);
        assertThat(localToken).isNotEqualTo(ACCESS_TOKEN);
        String userId = JsonPath.read(mvc.perform(get("/v1/auth/me").header("Authorization", "Bearer " + localToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.display_name").value("OIDC Test User"))
                .andReturn().getResponse().getContentAsString(), "$.id");
        mvc.perform(post(EXCHANGE).header("X-DatI-OIDC", "1").session(first.session()))
                .andExpect(status().isUnauthorized());
        callback(first, CALLBACK, "ok", first.state()).andExpect(redirectedUrl("/login?oidc=callback"));

        Login second = start("other");
        callback(second, "/auth/other/callback", "ok", second.state())
                .andExpect(redirectedUrl("/login?oidc=success"));
        mvc.perform(get("/v1/auth/me").header("Authorization", "Bearer " + exchange(second)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(userId));
        assertThat(users.count()).isEqualTo(originalUsers + 1);
        assertThat(users.findById(userId).orElseThrow().getName()).startsWith("oidc-");
        assertThat(TOKEN_REQUESTS.get()).isEqualTo(2);
        assertThat(USER_INFO_REQUESTS.get()).isEqualTo(2);
        assertThat(output.getAll()).doesNotContain(CLIENT_SECRET, ACCESS_TOKEN, "mock-provider-refresh", localToken);
    }

    @Test
    void rejectsMalformedCallbackWrongStateAndWrongProviderBeforeTokenExchange() throws Exception {
        Login login = start("oidc");
        mvc.perform(get(CALLBACK).session(login.session()).param("code", "ok"))
                .andExpect(redirectedUrl("/login?oidc=callback"));
        callback(login, CALLBACK, "ok", "wrong-state").andExpect(redirectedUrl("/login?oidc=callback"));
        callback(login, "/auth/other/callback", "ok", login.state())
                .andExpect(redirectedUrl("/login?oidc=callback"));
        mvc.perform(get(CALLBACK).session(login.session()).param("state", login.state()).param("code", "one", "two"))
                .andExpect(redirectedUrl("/login?oidc=callback"));
        assertThat(TOKEN_REQUESTS.get()).isZero();
        mvc.perform(get("/auth/unknown/login")).andExpect(status().isNotFound());
    }

    @Test
    void handlesProviderCancellationWithoutEchoingProviderErrors() throws Exception {
        Login login = start("oidc");
        mvc.perform(get(CALLBACK).session(login.session()).param("state", login.state())
                        .param("error", "access_denied").param("error_description", "private provider detail"))
                .andExpect(redirectedUrl("/login?oidc=denied"));
        assertThat(TOKEN_REQUESTS.get()).isZero();
    }

    @Test
    void rejectsTokenFailureInvalidNonceAndInvalidUserInfoWithoutCreatingUser(CapturedOutput output) throws Exception {
        long originalUsers = users.count();
        for (String[] scenario : new String[][] {{"token-error", "token"}, {"bad-nonce", "callback"},
                {"userinfo-error", "userinfo"}, {"other-subject", "userinfo"}}) {
            Login login = start("oidc");
            callback(login, CALLBACK, scenario[0], login.state()).andExpect(redirectedUrl("/login?oidc=" + scenario[1]));
            mvc.perform(post(EXCHANGE).header("X-DatI-OIDC", "1").session(login.session()))
                    .andExpect(status().isUnauthorized());
        }
        assertThat(users.count()).isEqualTo(originalUsers);
        assertThat(output.getAll()).doesNotContain(CLIENT_SECRET, ACCESS_TOKEN, "mock-provider-refresh", "private provider detail");
    }

    private Login start(String providerId) throws Exception {
        MvcResult result = mvc.perform(get("/auth/" + providerId + "/login"))
                .andExpect(status().is3xxRedirection()).andReturn();
        String location = result.getResponse().getRedirectedUrl();
        assertThat(location).startsWith(ISSUER + "/authorize?").doesNotContain(CLIENT_SECRET);
        var params = UriComponentsBuilder.fromUriString(location).build().getQueryParams();
        assertThat(params.getFirst("response_type")).isEqualTo("code");
        if ("oidc".equals(providerId)) {
            assertThat(params.getFirst("provider_hint")).isEqualTo("dingtalk");
            assertThat(params.getFirst("login_hint")).isNotNull();
            assertThat(UriUtils.decode(params.getFirst("login_hint"), StandardCharsets.UTF_8)).isEqualTo("a+b & team");
        } else {
            assertThat(params).doesNotContainKeys("provider_hint", "login_hint");
        }
        assertThat(params.getFirst("code_challenge_method")).isEqualTo("S256");
        assertThat(UriUtils.decode(params.getFirst("redirect_uri"), StandardCharsets.UTF_8))
                .isEqualTo("http://localhost/auth/" + providerId + "/callback");
        nonce = params.getFirst("nonce");
        challenge = params.getFirst("code_challenge");
        assertThat(nonce).isNotBlank();
        assertThat(challenge).isNotBlank();
        return new Login((MockHttpSession) result.getRequest().getSession(false),
                UriUtils.decode(params.getFirst("state"), StandardCharsets.UTF_8));
    }

    private ResultActions callback(Login login, String path, String code, String state) throws Exception {
        return mvc.perform(get(path).session(login.session()).param("code", code).param("state", state));
    }

    private String exchange(Login login) throws Exception {
        return JsonPath.read(mvc.perform(post(EXCHANGE).session(login.session()).header("X-DatI-OIDC", "1"))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andReturn().getResponse().getContentAsString(), "$.token");
    }

    private record Login(MockHttpSession session, String state) { }

    private static HttpServer provider() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/.well-known/openid-configuration", exchange -> reply(exchange, 200, """
                    {"issuer":"%1$s","authorization_endpoint":"%1$s/authorize","token_endpoint":"%1$s/token",
                    "userinfo_endpoint":"%1$s/userinfo","jwks_uri":"%1$s/jwks","response_types_supported":["code"],
                    "subject_types_supported":["public"],"id_token_signing_alg_values_supported":["RS256"],
                    "token_endpoint_auth_methods_supported":["client_secret_basic"]}
                    """.formatted(ISSUER)));
            server.createContext("/jwks", exchange -> {
                RSAPublicKey key = (RSAPublicKey) KEYS.getPublic();
                byte[] modulus = key.getModulus().toByteArray();
                reply(exchange, 200, """
                        {"keys":[{"kty":"RSA","kid":"test","n":"%s","e":"%s"}]}
                        """.formatted(base64(Arrays.copyOfRange(modulus, 1, modulus.length)),
                        base64(key.getPublicExponent().toByteArray())));
            });
            server.createContext("/token", OidcLoginTest::respondWithToken);
            server.createContext("/userinfo", OidcLoginTest::respondWithUserInfo);
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void respondWithToken(HttpExchange exchange) throws IOException {
        TOKEN_REQUESTS.incrementAndGet();
        Map<String, String> form = Arrays.stream(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)
                        .split("&")).map(pair -> pair.split("=", 2))
                .collect(Collectors.toMap(pair -> pair[0], pair -> java.net.URLDecoder.decode(pair[1], StandardCharsets.UTF_8)));
        String code = form.get("code");
        String expectedAuth = "Basic " + Base64.getEncoder().encodeToString(bytes("dati-test-client:" + CLIENT_SECRET));
        if (!expectedAuth.equals(exchange.getRequestHeaders().getFirst("Authorization"))
                || !"authorization_code".equals(form.get("grant_type"))
                || form.get("code_verifier") == null || !challenge.equals(
                        base64(java.util.HexFormat.of().parseHex(HashUtils.sha256Hex(form.get("code_verifier")))))
                || "token-error".equals(code)) {
            reply(exchange, 400, "{\"error\":\"invalid_grant\",\"error_description\":\"private provider detail\"}");
            return;
        }
        reply(exchange, 200, """
                {"access_token":"%s:%s","refresh_token":"mock-provider-refresh","token_type":"Bearer",
                "expires_in":300,"scope":"openid profile","id_token":"%s"}
                """.formatted(ACCESS_TOKEN, code, idToken("bad-nonce".equals(code) ? "wrong-nonce" : nonce)));
    }

    private static void respondWithUserInfo(HttpExchange exchange) throws IOException {
        USER_INFO_REQUESTS.incrementAndGet();
        String bearer = exchange.getRequestHeaders().getFirst("Authorization");
        if (bearer == null || !bearer.startsWith("Bearer " + ACCESS_TOKEN + ":") || bearer.endsWith(":userinfo-error")) {
            reply(exchange, 401, "{\"error\":\"invalid_token\"}");
            return;
        }
        reply(exchange, 200, "{\"sub\":\"%s\",\"name\":\"OIDC Test User\",\"preferred_username\":\"admin\"}"
                .formatted(bearer.endsWith(":other-subject") ? "mismatched" : subject));
    }

    private static String idToken(String claimNonce) {
        Instant now = Instant.now();
        String claims = """
                {"iss":"%s","sub":"%s","aud":"dati-test-client","iat":%d,"exp":%d,"nonce":"%s"}
                """.formatted(ISSUER, subject, now.getEpochSecond(), now.plusSeconds(300).getEpochSecond(), claimNonce);
        String unsigned = base64(bytes("{\"alg\":\"RS256\",\"kid\":\"test\"}")) + "." + base64(bytes(claims));
        try {
            Signature signer = Signature.getInstance("SHA256withRSA");
            signer.initSign(KEYS.getPrivate());
            signer.update(bytes(unsigned));
            return unsigned + "." + base64(signer.sign());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static KeyPair keys() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void reply(HttpExchange exchange, int status, String json) throws IOException {
        byte[] body = bytes(json);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, body.length);
        try (var output = exchange.getResponseBody()) {
            output.write(body);
        }
    }

    private static byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    private static String base64(byte[] value) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value);
    }
}
