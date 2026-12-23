package com.fairing.fairplay.core.service;

import com.fairing.fairplay.common.exception.CustomException;
import com.fairing.fairplay.core.dto.LoginRequest;
import com.fairing.fairplay.core.dto.LoginResponse;
import com.fairing.fairplay.core.util.JwtTokenProvider;
import com.fairing.fairplay.user.entity.Users;
import com.fairing.fairplay.user.entity.UserRoleCode;
import com.fairing.fairplay.user.repository.UserRepository;
import com.fairing.fairplay.user.repository.UserRoleCodeRepository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestTemplate;

import java.security.SecureRandom;
import java.util.Base64;

@Service
public class AuthService {

    // 과거 카카오 가입자 전원에게 저장된 공용 비밀번호. 이 값으로는 절대 로그인시키지 않는다.
    private static final String LEGACY_KAKAO_PASSWORD = "kakao_social";
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final UserRepository userRepository;
    private final UserRoleCodeRepository userRoleCodeRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtTokenProvider jwtTokenProvider;
    private final RefreshTokenService refreshTokenService;
    private final SessionService sessionService;

    private final String kakaoClientId;
    private final String kakaoRedirectUri;
    private final String kakaoClientSecret;

    public AuthService(
            UserRepository userRepository,
            UserRoleCodeRepository userRoleCodeRepository,
            PasswordEncoder passwordEncoder,
            JwtTokenProvider jwtTokenProvider,
            RefreshTokenService refreshTokenService,
            SessionService sessionService,
            @Value("${kakao.client-id}") String kakaoClientId,
            @Value("${kakao.redirect-uri}") String kakaoRedirectUri,
            @Value("${kakao.client-secret:}") String kakaoClientSecret
    ) {
        this.userRepository = userRepository;
        this.userRoleCodeRepository = userRoleCodeRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtTokenProvider = jwtTokenProvider;
        this.refreshTokenService = refreshTokenService;
        this.sessionService = sessionService;
        this.kakaoClientId = kakaoClientId;
        this.kakaoRedirectUri = kakaoRedirectUri;
        this.kakaoClientSecret = kakaoClientSecret;
    }

    // 로그인 + JWT 발급
    public LoginResponse login(LoginRequest request) {
        Users user = userRepository.findByEmail(request.getEmail())
                .orElse(null);

        if (user == null
                || LEGACY_KAKAO_PASSWORD.equals(request.getPassword())
                || !passwordEncoder.matches(request.getPassword(), user.getPassword())) {
            throw new CustomException(HttpStatus.UNAUTHORIZED, "이메일 또는 비밀번호가 올바르지 않습니다.");
        }

        if (user.getDeletedAt() != null) {
            throw new CustomException(HttpStatus.FORBIDDEN, "탈퇴한 회원입니다.");
        }

        long authenticatedAt = System.currentTimeMillis();
        sessionService.assertSessionCanBeIssued(user.getUserId(), authenticatedAt);
        String accessToken = jwtTokenProvider.generateAccessToken(
                user.getUserId(),
                user.getEmail(),
                user.getRoleCode().getCode(),
                user.getRoleCode().getId()
        );
        String refreshToken = jwtTokenProvider.generateRefreshToken(
                user.getUserId(),
                user.getEmail()
        );

        refreshTokenService.saveRefreshTokenIfAuthCurrent(
                user.getUserId(),
                refreshToken,
                jwtTokenProvider.getRefreshTokenExpiry(),
                authenticatedAt
        );

        return new LoginResponse(
                accessToken, 
                refreshToken,
                user.getUserId(),
                user.getEmail(),
                user.getRoleCode().getCode(),
                user.getRoleCode().getId().longValue(),
                authenticatedAt
        );
    }

    // 리프레시 토큰 재발급
    public LoginResponse refreshToken(String refreshToken) {
        if (!jwtTokenProvider.validateToken(refreshToken)) {
            throw new CustomException(HttpStatus.UNAUTHORIZED, "유효하지 않은 리프레시 토큰입니다.");
        }

        Long userId = jwtTokenProvider.getUserId(refreshToken);
        String redisToken = refreshTokenService.getRefreshToken(userId);

        if (redisToken == null || !redisToken.equals(refreshToken)) {
            throw new CustomException(HttpStatus.UNAUTHORIZED, "리프레시 토큰을 찾을 수 없습니다.");
        }

        Users user = userRepository.findById(userId)
                .orElseThrow(() -> new CustomException(HttpStatus.NOT_FOUND, "사용자를 찾을 수 없습니다."));

        if (user.getDeletedAt() != null) {
            throw new CustomException(HttpStatus.FORBIDDEN, "탈퇴한 회원입니다.");
        }

        long authenticatedAt = System.currentTimeMillis();
        sessionService.assertSessionCanBeIssued(user.getUserId(), authenticatedAt);
        String newAccessToken = jwtTokenProvider.generateAccessToken(
                user.getUserId(),
                user.getEmail(),
                user.getRoleCode().getCode(),
                user.getRoleCode().getId()
        );
        String newRefreshToken = jwtTokenProvider.generateRefreshToken(
                user.getUserId(),
                user.getEmail()
        );

        // 슬라이딩 세션 구현: 리프레시 토큰 사용 시 TTL 연장
        refreshTokenService.saveRefreshTokenIfAuthCurrent(
                user.getUserId(),
                newRefreshToken,
                jwtTokenProvider.getRefreshTokenExpiry(),
                authenticatedAt
        );
        
        return new LoginResponse(
                newAccessToken, 
                newRefreshToken,
                user.getUserId(),
                user.getEmail(),
                user.getRoleCode().getCode(),
                user.getRoleCode().getId().longValue(),
                authenticatedAt
        );
    }

    // 카카오 인가 코드로 사용자 정보 JSON을 가져온다.
    String fetchKakaoUserInfo(String code) {
        // 1. 카카오 토큰 요청
        RestTemplate restTemplate = new RestTemplate();
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_FORM_URLENCODED);

        MultiValueMap<String, String> params = new LinkedMultiValueMap<>();
        params.add("grant_type", "authorization_code");
        params.add("client_id", kakaoClientId);
        params.add("redirect_uri", kakaoRedirectUri);
        params.add("code", code);
        if (kakaoClientSecret != null && !kakaoClientSecret.isBlank()) {
            params.add("client_secret", kakaoClientSecret);
        }

        HttpEntity<MultiValueMap<String, String>> tokenRequest = new HttpEntity<>(params, headers);

        ResponseEntity<String> tokenResponse = restTemplate.postForEntity(
                "https://kauth.kakao.com/oauth/token",
                tokenRequest,
                String.class
        );

        String accessToken;
        try {
            ObjectMapper om = new ObjectMapper();
            JsonNode node = om.readTree(tokenResponse.getBody());
            accessToken = node.get("access_token").asString();
        } catch (Exception e) {
            throw new CustomException(HttpStatus.UNAUTHORIZED, "카카오 토큰 발급 실패");
        }

        // 2. 카카오 유저 정보 요청
        HttpHeaders userInfoHeaders = new HttpHeaders();
        userInfoHeaders.set("Authorization", "Bearer " + accessToken);
        HttpEntity<?> userInfoRequest = new HttpEntity<>(userInfoHeaders);

        ResponseEntity<String> userInfoResponse = restTemplate.exchange(
                "https://kapi.kakao.com/v2/user/me",
                HttpMethod.GET,
                userInfoRequest,
                String.class
        );

        return userInfoResponse.getBody();
    }

    public LoginResponse kakaoLogin(String code) {
        String userInfo = fetchKakaoUserInfo(code);

        String kakaoId = null;
        String nickname = null;
        String verifiedEmail = null;

        try {
            ObjectMapper om = new ObjectMapper();
            JsonNode userNode = om.readTree(userInfo);
            kakaoId = userNode.get("id").asString(); // 카카오 고유 userId
            JsonNode kakaoAccount = userNode.get("kakao_account");
            if (kakaoAccount != null) {
                // 카카오가 유효·인증을 모두 확인한 이메일만 기존 계정과 연결한다.
                if (kakaoAccount.has("email")
                        && kakaoAccount.path("is_email_valid").asBoolean(false)
                        && kakaoAccount.path("is_email_verified").asBoolean(false)) {
                    verifiedEmail = kakaoAccount.get("email").asString();
                }
                if (kakaoAccount.has("profile")) {
                    nickname = kakaoAccount.get("profile").get("nickname").asString();
                }
            }
        } catch (Exception e) {
            throw new CustomException(HttpStatus.UNAUTHORIZED, "카카오 유저 정보 파싱 실패");
        }

        if (kakaoId == null || kakaoId.isBlank()) {
            throw new CustomException(HttpStatus.UNAUTHORIZED, "카카오 아이디 수신 실패");
        }

        // 인증된 이메일이 없으면 이메일 대신 카카오 고유 ID로만 식별되는 별도 계정을 쓴다.
        // '@'가 없는 값이라 일반 회원가입·로그인(@Email 검증)으로는 선점하거나 접근할 수 없다.
        final String userEmail = (verifiedEmail != null && !verifiedEmail.isBlank())
                ? verifiedEmail
                : "kakao_" + kakaoId;
        final String finalNickname = nickname != null ? nickname : "kakaoUser";

        Users user = userRepository.findByEmail(userEmail)
                .orElseGet(() -> {
                    UserRoleCode userRole = userRoleCodeRepository.findByCode("COMMON")
                            .orElseThrow(() -> new CustomException(HttpStatus.INTERNAL_SERVER_ERROR, "기본 권한 코드(COMMON)가 없습니다."));
                    Users newUser = Users.builder()
                            .email(userEmail)
                            .nickname(finalNickname)
                            .password(passwordEncoder.encode(randomUnusablePassword())) // 비밀번호 로그인 불가
                            .roleCode(userRole)
                            .name(finalNickname)
                            .phone("01000000000") // 더미값, 추후 수정
                            .build();
                    userRepository.save(newUser);
                    return newUser;
                });

        if (user.getDeletedAt() != null) {
            throw new CustomException(HttpStatus.FORBIDDEN, "탈퇴한 회원입니다.");
        }

        long authenticatedAt = System.currentTimeMillis();
        sessionService.assertSessionCanBeIssued(user.getUserId(), authenticatedAt);
        // JWT, refreshToken 발급
        String ourAccessToken = jwtTokenProvider.generateAccessToken(
                user.getUserId(),
                user.getEmail(),
                user.getRoleCode().getCode(),
                user.getRoleCode().getId()
        );
        String ourRefreshToken = jwtTokenProvider.generateRefreshToken(
                user.getUserId(),
                user.getEmail()
        );
        refreshTokenService.saveRefreshTokenIfAuthCurrent(
                user.getUserId(),
                ourRefreshToken,
                jwtTokenProvider.getRefreshTokenExpiry(),
                authenticatedAt
        );

        return new LoginResponse(
                ourAccessToken, 
                ourRefreshToken,
                user.getUserId(),
                user.getEmail(),
                user.getRoleCode().getCode(),
                user.getRoleCode().getId().longValue(),
                authenticatedAt
        );
    }

    private static String randomUnusablePassword() {
        byte[] bytes = new byte[32];
        SECURE_RANDOM.nextBytes(bytes);
        return Base64.getEncoder().withoutPadding().encodeToString(bytes);
    }

}
