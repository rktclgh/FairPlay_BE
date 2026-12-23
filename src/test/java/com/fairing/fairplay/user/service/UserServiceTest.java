package com.fairing.fairplay.user.service;

import com.fairing.fairplay.ai.rag.service.RagIndexingEventPublisher;
import com.fairing.fairplay.common.exception.CustomException;
import com.fairing.fairplay.core.email.entity.EmailServiceFactory;
import com.fairing.fairplay.core.email.service.EmailVerificationService;
import com.fairing.fairplay.core.email.service.TemporaryPasswordEmailService;
import com.fairing.fairplay.core.service.UserSessionRevocationService;
import com.fairing.fairplay.event.repository.EventRepository;
import com.fairing.fairplay.user.dto.UserRegisterRequestDto;
import com.fairing.fairplay.user.entity.UserRoleCode;
import com.fairing.fairplay.user.entity.Users;
import com.fairing.fairplay.user.repository.EventAdminRepository;
import com.fairing.fairplay.user.repository.UserRepository;
import com.fairing.fairplay.user.repository.UserRoleCodeRepository;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class UserServiceTest {

    private static final String EMAIL = "user@example.test";

    private final UserRepository userRepository = mock(UserRepository.class);
    private final UserRoleCodeRepository roleRepository = mock(UserRoleCodeRepository.class);
    private final PasswordEncoder passwordEncoder = new BCryptPasswordEncoder(4);
    private final EmailServiceFactory emailServiceFactory = mock(EmailServiceFactory.class);
    private final EmailVerificationService emailVerificationService = mock(EmailVerificationService.class);
    private final UserSessionRevocationService revocationService = mock(UserSessionRevocationService.class);
    private final TemporaryPasswordEmailService mailService = mock(TemporaryPasswordEmailService.class);

    private final UserService userService = new UserService(
            userRepository, roleRepository, passwordEncoder, emailServiceFactory, emailVerificationService,
            mock(EventAdminRepository.class), mock(EventRepository.class), revocationService,
            mock(RagIndexingEventPublisher.class));

    @Test
    void registerIsRefusedWithoutEmailVerification() {
        doThrow(new CustomException(HttpStatus.BAD_REQUEST, "이메일 인증이 필요합니다."))
                .when(emailVerificationService).consumeVerifiedEmail(EMAIL);

        assertThatThrownBy(() -> userService.register(registerRequest())).isInstanceOf(CustomException.class);

        verify(userRepository, never()).save(any());
    }

    @Test
    void registerSucceedsAndConsumesVerification() {
        when(roleRepository.findByCode("COMMON")).thenReturn(Optional.of(mock(UserRoleCode.class)));

        userService.register(registerRequest());

        verify(emailVerificationService).consumeVerifiedEmail(EMAIL);
        verify(userRepository).save(any(Users.class));
    }

    @Test
    void changePasswordRevokesSessions() {
        Users user = storedUser();

        userService.changePassword(7L, "old-password", "new-password");

        assertThat(passwordEncoder.matches("new-password", user.getPassword())).isTrue();
        verify(revocationService).revokeAfterCommit(7L);
    }

    @Test
    void wrongCurrentPasswordDoesNotRevokeSessions() {
        storedUser();

        assertThatThrownBy(() -> userService.changePassword(7L, "wrong", "new-password"))
                .isInstanceOf(IllegalArgumentException.class);

        verifyNoInteractions(revocationService);
    }

    @Test
    void temporaryPasswordRevokesSessions() {
        storedUser();
        when(emailServiceFactory.getService(EmailServiceFactory.EmailType.TEMPORARY_PASSWORD)).thenReturn(mailService);

        userService.sendTemporaryPassword(EMAIL);

        verify(mailService).send(any(), any(Object[].class));
        verify(revocationService).revokeAfterCommit(7L);
    }

    private Users storedUser() {
        Users user = Users.builder().userId(7L).email(EMAIL)
                .password(passwordEncoder.encode("old-password")).build();
        when(userRepository.findById(7L)).thenReturn(Optional.of(user));
        when(userRepository.findByEmail(anyString())).thenReturn(Optional.of(user));
        return user;
    }

    private UserRegisterRequestDto registerRequest() {
        UserRegisterRequestDto dto = new UserRegisterRequestDto();
        dto.setEmail(EMAIL);
        dto.setPassword("password1");
        dto.setName("name");
        dto.setNickname("nick");
        dto.setPhone("01000000000");
        dto.setRoleCodeId(4);
        return dto;
    }
}
