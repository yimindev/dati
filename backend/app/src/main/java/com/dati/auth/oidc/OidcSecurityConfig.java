package com.dati.auth.oidc;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.http.converter.FormHttpMessageConverter;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.endpoint.OAuth2AccessTokenResponseClient;
import org.springframework.security.oauth2.client.endpoint.OAuth2AuthorizationCodeGrantRequest;
import org.springframework.security.oauth2.client.endpoint.RestClientAuthorizationCodeTokenResponseClient;
import org.springframework.security.oauth2.client.http.OAuth2ErrorResponseErrorHandler;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserRequest;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserService;
import org.springframework.security.oauth2.client.userinfo.DefaultOAuth2UserService;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserService;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizedClientRepository;
import org.springframework.security.oauth2.core.OAuth2AuthorizationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.http.converter.OAuth2AccessTokenResponseHttpMessageConverter;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.context.NullSecurityContextRepository;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestTemplate;

import java.net.http.HttpClient;
import java.time.Duration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(OidcClients.Properties.class)
class OidcSecurityConfig {

    @Bean
    OidcClients oidcClients(OidcClients.Properties properties) {
        return new OidcClients(properties);
    }

    @Bean
    SecurityFilterChain oidcSecurity(HttpSecurity http, OidcClients clients, OidcLoginSession login) throws Exception {
        http.securityMatcher(OidcAuthorizationRequests::matches)
                .authorizeHttpRequests(requests -> requests.anyRequest().permitAll())
                .requestCache(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .securityContext(context -> context.securityContextRepository(new NullSecurityContextRepository()));

        if (clients.enabled()) {
            OidcAuthorizationRequests requests = new OidcAuthorizationRequests(clients);
            http.oauth2Login(oidc -> oidc
                    .loginPage("/login")
                    .clientRegistrationRepository(clients)
                    .authorizedClientRepository(new TransientAuthorizedClients())
                    .authorizationEndpoint(endpoint -> endpoint
                            .authorizationRequestResolver(requests).authorizationRequestRepository(requests))
                    .redirectionEndpoint(endpoint -> endpoint.baseUri(OidcAuthorizationRequests.CALLBACK))
                    .tokenEndpoint(endpoint -> endpoint.accessTokenResponseClient(tokenClient()))
                    .userInfoEndpoint(endpoint -> endpoint.oidcUserService(userInfoService()))
                    .successHandler(login::success)
                    .failureHandler(login::failed));
        }
        return http.build();
    }

    private static OAuth2AccessTokenResponseClient<OAuth2AuthorizationCodeGrantRequest> tokenClient() {
        RestClientAuthorizationCodeTokenResponseClient client = new RestClientAuthorizationCodeTokenResponseClient();
        client.setRestClient(RestClient.builder().requestFactory(requestFactory())
                .messageConverters(converters -> {
                    converters.clear();
                    converters.add(new FormHttpMessageConverter());
                    converters.add(new OAuth2AccessTokenResponseHttpMessageConverter());
                })
                .defaultStatusHandler(new OAuth2ErrorResponseErrorHandler()).build());
        return request -> {
            try {
                return client.getTokenResponse(request);
            } catch (RuntimeException ex) {
                throw new OAuth2AuthorizationException(new OAuth2Error(OidcLoginSession.TOKEN_ERROR));
            }
        };
    }

    private static OAuth2UserService<OidcUserRequest, OidcUser> userInfoService() {
        RestTemplate rest = new RestTemplate(requestFactory());
        rest.setErrorHandler(new OAuth2ErrorResponseErrorHandler());
        DefaultOAuth2UserService userInfo = new DefaultOAuth2UserService();
        userInfo.setRestOperations(rest);
        OidcUserService delegate = new OidcUserService();
        delegate.setOauth2UserService(userInfo);
        delegate.setRetrieveUserInfo(request -> true);
        return request -> {
            try {
                return delegate.loadUser(request);
            } catch (RuntimeException ex) {
                throw OidcLoginSession.failure(OidcLoginSession.USER_INFO_ERROR);
            }
        };
    }

    private static JdkClientHttpRequestFactory requestFactory() {
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(Duration.ofSeconds(10));
        return factory;
    }

    /** The provider's tokens are scoped to exchanging the code and retrieving UserInfo. */
    private static final class TransientAuthorizedClients implements OAuth2AuthorizedClientRepository {
        @Override
        public <T extends OAuth2AuthorizedClient> T loadAuthorizedClient(String id, Authentication principal,
                                                                        HttpServletRequest request) {
            return null;
        }

        @Override
        public void saveAuthorizedClient(OAuth2AuthorizedClient client, Authentication principal,
                                         HttpServletRequest request, HttpServletResponse response) { }

        @Override
        public void removeAuthorizedClient(String id, Authentication principal, HttpServletRequest request,
                                           HttpServletResponse response) { }
    }
}
