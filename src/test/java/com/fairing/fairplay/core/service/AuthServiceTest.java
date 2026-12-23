package com.fairing.fairplay.core.service;

import com.fairing.fairplay.common.exception.CustomException;
import com.fairing.fairplay.core.dto.LoginRequest;
import com.fairing.fairplay.core.util.JwtTokenProvider;
import com.fairing.fairplay.user.entity.UserRoleCode;
import com.fairing.fairplay.user.entity.Users;
import com.fairing.fairplay.user.repository.UserRepository;
import com.fairing.fairplay.user.repository.UserRoleCodeRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AuthServiceTest {

    private static final String EMAIL = "victim@example.test";

    private final UserRepository userRepository = mock(UserRepository.class);
    private final UserRoleCodeRepository roleRepository = mock(UserRoleCodeRepository.class);
    private final PasswordEncoder passwordEncoder = new BCryptPasswordEncoder(4);
    private final UserRoleCode commonRole = mock(UserRoleCode.class);

    private AuthService authService;

    @BeforeEach
    void setUp() {
        when(commonRole.getId()).thenReturn(4);
        when(commonRole.getCode()).thenReturn("COMMON");
        when(roleRepository.findByCode("COMMON")).thenReturn(Optional.of(commonRole));
        when(userRepository.findByEmail(anyString())).thenReturn(Optional.empty());
        authService = spy(new AuthService(userRepository, roleRepository, passwordEncoder,
                mock(JwtTokenProvider.class), mock(RefreshTokenService.class), mock(SessionService.class),
                "client", "redirect", ""));
    }

    @Test
    void legacySharedKakaoPasswordIsRefusedWithSameErrorAsWrongPassword() {
        existingUser(7L, EMAIL, "kakao_social");

        assertThatThrownBy(() -> authService.login(loginRequest(EMAIL, "kakao_social")))
                .isInstanceOfSatisfying(CustomException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED);
                    assertThat(e.getMessage()).isEqualTo("이메일 또는 비밀번호가 올바르지 않습니다.");
                });
    }

    @Test
    void normalPasswordLoginStillWorks() {
        existingUser(7L, EMAIL, "correct-password");

        assertThat(authService.login(loginRequest(EMAIL, "correct-password")).getUserId()).isEqualTo(7L);
    }

    @Test
    void newKakaoUsersGetDistinctRandomPasswords() {
        kakaoReturns(1L, "a@example.test", true, true);
        authService.kakaoLogin("code");
        kakaoReturns(2L, "b@example.test", true, true);
        authService.kakaoLogin("code");

        ArgumentCaptor<Users> saved = ArgumentCaptor.forClass(Users.class);
        verify(userRepository, times(2)).save(saved.capture());
        assertThat(saved.getAllValues()).extracting(Users::getEmail)
                .containsExactly("a@example.test", "b@example.test");
        assertThat(saved.getAllValues()).allSatisfy(user ->
                assertThat(passwordEncoder.matches("kakao_social", user.getPassword())).isFalse());
    }

    @Test
    void verifiedKakaoEmailLinksToExistingAccount() {
        existingUser(7L, EMAIL, "correct-password");
        kakaoReturns(99L, EMAIL, true, true);

        assertThat(authService.kakaoLogin("code").getUserId()).isEqualTo(7L);
        verify(userRepository, never()).save(any());
    }

    @Test
    void unverifiedOrInvalidKakaoEmailDoesNotReachExistingAccount() {
        existingUser(7L, EMAIL, "correct-password");

        for (boolean[] flags : new boolean[][]{{true, false}, {false, true}, {false, false}}) {
            kakaoReturns(99L, EMAIL, flags[0], flags[1]);
            assertThat(authService.kakaoLogin("code").getEmail()).isEqualTo("kakao_99");
        }
    }

    @Test
    void missingVerificationFlagsAreTreatedAsUnverified() {
        existingUser(7L, EMAIL, "correct-password");
        doReturn("{\"id\":99,\"kakao_account\":{\"email\":\"" + EMAIL + "\"}}")
                .when(authService).fetchKakaoUserInfo("code");

        assertThat(authService.kakaoLogin("code").getEmail()).isEqualTo("kakao_99");
    }

    private void kakaoReturns(long id, String email, boolean valid, boolean verified) {
        doReturn("""
                {"id":%d,"kakao_account":{"email":"%s","is_email_valid":%s,"is_email_verified":%s,
                 "profile":{"nickname":"nick"}}}""".formatted(id, email, valid, verified))
                .when(authService).fetchKakaoUserInfo("code");
    }

    private void existingUser(Long id, String email, String rawPassword) {
        when(userRepository.findByEmail(email)).thenReturn(Optional.of(Users.builder()
                .userId(id).email(email).password(passwordEncoder.encode(rawPassword)).roleCode(commonRole).build()));
    }

    private LoginRequest loginRequest(String email, String password) {
        LoginRequest request = new LoginRequest();
        ReflectionTestUtils.setField(request, "email", email);
        ReflectionTestUtils.setField(request, "password", password);
        return request;
    }
}
