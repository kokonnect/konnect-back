package com.example.konnect_backend.domain.auth;

import com.example.konnect_backend.domain.auth.dto.response.SocialUserInfo;
import com.example.konnect_backend.domain.auth.service.AppleOAuthService;
import com.example.konnect_backend.domain.auth.service.AppleTokenService;
import com.example.konnect_backend.domain.user.entity.SocialAccount;
import com.example.konnect_backend.domain.user.entity.status.Provider;
import com.example.konnect_backend.domain.user.repository.SocialAccountRepository;
import com.example.konnect_backend.domain.user.repository.UserRepository;
import com.example.konnect_backend.global.config.AppleOAuthProperties;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.*;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.client.RestTemplate;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.spec.ECGenParameterSpec;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AppleTokenTest extends ReviewLoginFixture {
    private static final KeyPair KEY = testKey();
    @Autowired RestTemplate restTemplate;
    @Autowired SocialAccountRepository accounts;
    @Autowired UserRepository users;
    @MockBean AppleOAuthService identities;

    static KeyPair testKey() {
        try {
            var generator = KeyPairGenerator.getInstance("EC");
            generator.initialize(new ECGenParameterSpec("secp256r1"));
            return generator.generateKeyPair();
        } catch (GeneralSecurityException e) {
            throw new AssertionError(e);
        }
    }

    @DynamicPropertySource
    static void settings(DynamicPropertyRegistry registry) {
        registry.add("apple.client-id", () -> "test-app");
        registry.add("apple.key-id", () -> "test-key");
        registry.add("apple.team-id", () -> "test-team");
        registry.add("apple.private-key", () -> "-----BEGIN PRIVATE KEY-----\\n"
                + Base64.getEncoder().encodeToString(KEY.getPrivate().getEncoded()) + "\\n-----END PRIVATE KEY-----");
    }

    private Map<String, String> form(MockClientHttpRequest request) {
        assertThat(request.getMethod()).isEqualTo(HttpMethod.POST);
        assertThat(request.getHeaders().getContentType().isCompatibleWith(MediaType.APPLICATION_FORM_URLENCODED)).isTrue();
        return Arrays.stream(request.getBodyAsString().split("&")).map(pair -> pair.split("=", 2))
                .collect(Collectors.toMap(pair -> pair[0], pair -> URLDecoder.decode(pair[1], StandardCharsets.UTF_8)));
    }

    private void expectExchange(MockRestServiceServer apple, String code, String token) {
        apple.expect(requestTo("https://appleid.apple.com/auth/token")).andExpect(request -> {
            var data = form((MockClientHttpRequest) request);
            assertThat(data.get("grant_type")).isEqualTo("authorization_code");
            assertThat(data.get("code")).isEqualTo(code);
            assertThat(data.get("client_id")).isEqualTo("test-app");
            var jwt = Jwts.parserBuilder().setSigningKey(KEY.getPublic()).build().parseClaimsJws(data.get("client_secret"));
            assertThat(jwt.getHeader().getAlgorithm()).isEqualTo("ES256");
            assertThat(jwt.getHeader().getKeyId()).isEqualTo("test-key");
            var claims = jwt.getBody();
            assertThat(claims.getIssuer()).isEqualTo("test-team");
            assertThat(claims.getSubject()).isEqualTo("test-app");
            assertThat(claims.getAudience()).isEqualTo("https://appleid.apple.com");
            assertThat(claims.getIssuedAt().toInstant()).isBetween(Instant.now().minusSeconds(10), Instant.now());
            assertThat(claims.getExpiration().toInstant()).isEqualTo(claims.getIssuedAt().toInstant().plusSeconds(300));
        }).andRespond(withSuccess("{\"refresh_token\":\"" + token + "\",\"id_token\":\"identity\"}", MediaType.APPLICATION_JSON));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void exchangesOnSignupAndLoginThenDeletesEvenIfRevocationFails(boolean failRevocation) throws Exception {
        String subject = UUID.randomUUID().toString();
        when(identities.getUserInfo("identity")).thenReturn(SocialUserInfo.builder().providerUserId(subject).build());
        var factory = restTemplate.getRequestFactory();
        var apple = MockRestServiceServer.bindTo(restTemplate).build();
        try {
            expectExchange(apple, "signup-code", "first");
            expectExchange(apple, "login-code", "second");
            apple.expect(requestTo("https://appleid.apple.com/auth/token")).andRespond(withBadRequest());
            apple.expect(requestTo("https://appleid.apple.com/auth/revoke")).andExpect(request -> {
                assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                var data = form((MockClientHttpRequest) request);
                assertThat(data.get("token")).isEqualTo("second");
                assertThat(data.get("token_type_hint")).isEqualTo("refresh_token");
                assertThat(data.get("client_id")).isEqualTo("test-app");
                assertThat(data.get("client_secret")).isNotBlank();
            }).andRespond(failRevocation ? withServerError() : withSuccess());
            var signup = mvc.perform(post("/api/auth/oauth/signup").contentType(MediaType.APPLICATION_JSON)
                    .content(mapper.writeValueAsBytes(Map.of("provider", "APPLE", "providerUserId", subject,
                            "name", "Tester", "authorizationCode", "signup-code")))).andExpect(status().isOk()).andReturn();
            var result = mapper.readTree(signup.getResponse().getContentAsByteArray()).required("result");
            assertThat(accounts.findByProviderAndProviderUserId(Provider.APPLE, subject).orElseThrow().getAppleRefreshToken()).isEqualTo("first");
            mvc.perform(post("/api/auth/oauth/login").contentType(MediaType.APPLICATION_JSON)
                    .content(mapper.writeValueAsBytes(Map.of("provider", "APPLE", "idToken", "identity",
                            "authorizationCode", "login-code")))).andExpect(status().isOk());
            assertThat(accounts.findByProviderAndProviderUserId(Provider.APPLE, subject).orElseThrow().getAppleRefreshToken()).isEqualTo("second");
            mvc.perform(post("/api/auth/oauth/login").contentType(MediaType.APPLICATION_JSON)
                    .content(mapper.writeValueAsBytes(Map.of("provider", "APPLE", "idToken", "identity",
                            "authorizationCode", "expired-code")))).andExpect(status().isOk());
            mvc.perform(delete("/api/users/me").header("Authorization", "Bearer " + result.required("accessToken").asText()))
                    .andExpect(status().isOk());
            assertThat(users.existsById(result.required("userId").asLong())).isFalse();
            apple.verify();
        } finally {
            restTemplate.setRequestFactory(factory);
        }
    }

    @Test
    void skipsExchangeAndRevocationWhenKeyIsMissing() {
        var http = mock(RestTemplate.class);
        var service = new AppleTokenService(new AppleOAuthProperties(), http, identities);
        service.exchange(SocialAccount.builder().provider(Provider.APPLE).build(), "code");
        service.revoke("token");
        verifyNoInteractions(http);
    }
}
