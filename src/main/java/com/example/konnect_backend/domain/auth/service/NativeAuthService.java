package com.example.konnect_backend.domain.auth.service;

import com.example.konnect_backend.domain.auth.dto.request.NativeOAuthRequest;
import com.example.konnect_backend.domain.auth.dto.request.NativeSignUpRequest;
import com.example.konnect_backend.domain.auth.dto.response.OAuthLoginResponse;
import com.example.konnect_backend.domain.auth.dto.response.SignUpResponse;
import com.example.konnect_backend.domain.auth.dto.response.SocialUserInfo;
import com.example.konnect_backend.domain.user.entity.SocialAccount;
import com.example.konnect_backend.domain.user.entity.User;
import com.example.konnect_backend.domain.user.entity.status.Provider;
import com.example.konnect_backend.domain.user.repository.SocialAccountRepository;
import com.example.konnect_backend.domain.user.repository.UserRepository;
import com.example.konnect_backend.global.code.status.ErrorStatus;
import com.example.konnect_backend.global.exception.GeneralException;
import com.example.konnect_backend.global.security.JwtTokenProvider;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;
import com.example.konnect_backend.domain.user.entity.status.Language;

/**
 * 네이티브 앱용 인증 서비스
 * - 소셜 로그인/회원가입 처리
 */
@Slf4j
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class NativeAuthService {

    private final NativeOAuthService nativeOAuthService;
    private final UserRepository userRepository;
    private final SocialAccountRepository socialAccountRepository;
    private final JwtTokenProvider jwtTokenProvider;
    private final AppleTokenService appleTokenService;
    private final DataMergeService dataMergeService;

    /**
     * 소셜 로그인 처리
     * 1. 소셜 토큰으로 사용자 정보 조회
     * 2. 기존 회원이면 JWT 발급
     * 3. 신규 사용자면 회원가입 필요 응답
     */
    @Transactional
    public OAuthLoginResponse socialLogin(NativeOAuthRequest request) {
        Provider provider = request.getProvider();

        if (provider == Provider.APPLE) {
            if (request.getIdToken() == null || request.getIdToken().isBlank()) {
                throw new GeneralException(ErrorStatus.OAUTH_TOKEN_INVALID);
            }
        } else {
            if (request.getAccessToken() == null || request.getAccessToken().isBlank()) {
                throw new GeneralException(ErrorStatus.OAUTH_TOKEN_INVALID);
            }
        }

        // 1. 소셜 플랫폼에서 사용자 정보 조회
        SocialUserInfo socialUserInfo = nativeOAuthService.getUserInfo(request);
        String providerUserId = socialUserInfo.getProviderUserId();

        log.info("소셜 로그인 시도: provider={}, providerUserId={}", provider, providerUserId);

        // 2. 기존 소셜 계정 조회
        Optional<SocialAccount> existingSocialAccount = socialAccountRepository
                .findByProviderAndProviderUserId(provider, providerUserId);

        if (existingSocialAccount.isPresent()) {
            // 기존 회원 - JWT 발급
            User user = existingSocialAccount.get().getUser();

            String deviceUuid = request.getDeviceUuid();
            if (deviceUuid != null && !deviceUuid.isBlank()) {
                dataMergeService.mergeGuestToUser(deviceUuid, user.getId());
            }

            appleTokenService.exchange(existingSocialAccount.get(), request.getAuthorizationCode());
            return memberLogin(user, provider);

        }

        // 3. 신규 사용자 - 회원가입 필요
        log.info("신규 사용자 - 회원가입 필요: providerUserId={}", providerUserId);
        return OAuthLoginResponse.signUpRequired(providerUserId, provider,socialUserInfo.getEmail());
    }

    @Transactional
    public OAuthLoginResponse loginReviewMember() {
        SocialAccount account = socialAccountRepository.findByProviderAndProviderUserId(Provider.REVIEW, "reviewer")
                .orElseGet(() -> {
                    User user = userRepository.save(User.builder().name("Reviewer").language(Language.KOREAN).build());
                    return socialAccountRepository.save(SocialAccount.builder()
                            .user(user).provider(Provider.REVIEW).providerUserId("reviewer").build());
                });
        return memberLogin(account.getUser(), Provider.REVIEW);
    }

    private OAuthLoginResponse memberLogin(User user, Provider provider) {
        Long id = user.getId();
        return OAuthLoginResponse.memberLogin(jwtTokenProvider.createToken(id, "USER"),
                jwtTokenProvider.createRefreshToken(id), id, provider, "USER");
    }

    /**
     * 회원가입 처리
     * 1. providerUserId 중복 확인
     * 2. User 생성 + SocialAccount 연결
     * 3. 게스트 데이터 병합 (선택)
     * 4. JWT 발급
     */
    @Transactional
    public SignUpResponse signUp(NativeSignUpRequest request) {
        Provider provider = request.getProvider();
        if (provider == Provider.REVIEW) {
            throw new GeneralException(ErrorStatus.UNSUPPORTED_OAUTH_PROVIDER);
        }
        String providerUserId = request.getProviderUserId();

        log.info("회원가입 시도: provider={}, providerUserId={}", provider, providerUserId);

        // 1. 이미 가입된 소셜 계정인지 확인
        if (socialAccountRepository.findByProviderAndProviderUserId(provider, providerUserId).isPresent()) {
            throw new GeneralException(ErrorStatus.SOCIAL_ACCOUNT_ALREADY_EXISTS);
        }

        // 2. 이메일 중복 확인 (이메일이 제공된 경우)
        if (request.getEmail() != null && !request.getEmail().isBlank()) {
            if (userRepository.findByEmail(request.getEmail()).isPresent()) {
                throw new GeneralException(ErrorStatus.EMAIL_DUPLICATE);
            }
        }

        // 3. User 생성
        User user = User.builder()
                .name(request.getName())
                .email(request.getEmail())
                .language(request.getLanguage())
                .guest(false)
                .build();
        user = userRepository.save(user);

        // 4. SocialAccount 생성 및 연결
        SocialAccount socialAccount = SocialAccount.builder()
                .user(user)
                .provider(provider)
                .providerUserId(providerUserId)
                .build();
        socialAccountRepository.save(socialAccount);

        dataMergeService.mergeGuestToUser(request.getDeviceUuid(), user.getId());

        String accessToken = jwtTokenProvider.createToken(user.getId(), "USER");
        String refreshToken = jwtTokenProvider.createRefreshToken(user.getId());

        appleTokenService.exchange(socialAccount, request.getAuthorizationCode());
        log.info("회원가입 완료: userId={}", user.getId());
        return SignUpResponse.of(user.getId(), accessToken, refreshToken);
    }


}
