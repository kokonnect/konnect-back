package com.example.konnect_backend.domain.auth.service;

import com.example.konnect_backend.domain.user.entity.SocialAccount;
import com.example.konnect_backend.domain.user.entity.status.Provider;
import com.example.konnect_backend.global.config.AppleOAuthProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.*;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestTemplate;

import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;

@Service
@Slf4j
@RequiredArgsConstructor
public class AppleTokenService {
    private static final String APPLE = "https://appleid.apple.com";
    private final AppleOAuthProperties properties;
    private final RestTemplate restTemplate;
    private final AppleOAuthService appleOAuthService;

    private record Tokens(@JsonProperty("refresh_token") String refreshToken,
                          @JsonProperty("id_token") String idToken) {}

    private boolean configured() {
        return StringUtils.hasText(properties.getPrivateKey()) && StringUtils.hasText(properties.getKeyId())
                && StringUtils.hasText(properties.getClientId()) && StringUtils.hasText(properties.getTeamId());
    }

    private MultiValueMap<String, String> credentials() throws GeneralSecurityException {
        String pem = properties.getPrivateKeyFormatted().replace("-----BEGIN PRIVATE KEY-----", "")
                .replace("-----END PRIVATE KEY-----", "").replaceAll("\\s", "");
        var key = KeyFactory.getInstance("EC").generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(pem)));
        Instant now = Instant.now();
        String secret = Jwts.builder().setHeaderParam("kid", properties.getKeyId())
                .setIssuer(properties.getTeamId()).setIssuedAt(Date.from(now)).setExpiration(Date.from(now.plusSeconds(300)))
                .setAudience(APPLE).setSubject(properties.getClientId()).signWith(key, SignatureAlgorithm.ES256).compact();
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("client_id", properties.getClientId());
        form.add("client_secret", secret);
        return form;
    }

    private HttpEntity<MultiValueMap<String, String>> request(MultiValueMap<String, String> form) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_FORM_URLENCODED);
        return new HttpEntity<>(form, headers);
    }

    public void exchange(SocialAccount account, String code) {
        if (account.getProvider() != Provider.APPLE || !StringUtils.hasText(code) || !configured()) return;
        try {
            var form = credentials();
            form.add("grant_type", "authorization_code");
            form.add("code", code);
            Tokens tokens = restTemplate.postForObject(APPLE + "/auth/token", request(form), Tokens.class);
            if (tokens != null && StringUtils.hasText(tokens.refreshToken()) && tokens.refreshToken().length() <= 512
                    && StringUtils.hasText(tokens.idToken()) && account.getProviderUserId().equals(
                    appleOAuthService.getUserInfo(tokens.idToken()).getProviderUserId())) {
                account.updateAppleRefreshToken(tokens.refreshToken());
            } else {
                log.warn("Apple token exchange returned unusable credentials");
            }
        } catch (Exception e) {
            log.warn("Apple token exchange failed ({})", e.getClass().getSimpleName());
        }
    }

    public void revoke(String token) {
        if (!StringUtils.hasText(token) || !configured()) return;
        try {
            var form = credentials();
            form.add("token", token);
            form.add("token_type_hint", "refresh_token");
            restTemplate.postForEntity(APPLE + "/auth/revoke", request(form), Void.class);
        } catch (Exception e) {
            log.warn("Apple token revocation failed ({})", e.getClass().getSimpleName());
        }
    }
}
