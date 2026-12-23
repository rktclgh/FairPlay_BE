package com.fairing.fairplay.core.email.service;

import com.fairing.fairplay.common.exception.CustomException;
import com.fairing.fairplay.core.email.dto.EmailCodeVerifyRequestDto;
import com.fairing.fairplay.core.email.entity.EmailServiceFactory;
import com.fairing.fairplay.core.email.entity.EmailVerification;
import com.fairing.fairplay.core.email.repository.EmailVerificationRepository;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class EmailVerificationServiceTest {

    private static final String EMAIL = "user@example.test";

    private final EmailVerificationRepository repository = mock(EmailVerificationRepository.class);
    private final EmailVerificationService service =
            new EmailVerificationService(repository, mock(EmailServiceFactory.class));

    @Test
    void verifiedEmailCanBeConsumedOnceAfterCorrectCode() {
        EmailVerification row = stored(false, 5);

        service.verifyCode(request("123456"));

        assertThat(row.getVerified()).isTrue();
        assertThat(row.getExpiresAt()).isAfter(LocalDateTime.now().plusMinutes(25));
        service.consumeVerifiedEmail(EMAIL);
        verify(repository).delete(row);
    }

    @Test
    void consumeRefusesMissingUnverifiedAndExpiredRows() {
        when(repository.findByEmail(EMAIL)).thenReturn(Optional.empty());
        assertRefused();
        stored(false, 5);
        assertRefused();
        stored(true, -1);
        assertRefused();
    }

    @Test
    void wrongCodeIsRefusedEvenWhenEmailIsAlreadyVerified() {
        stored(true, 5);

        assertThatThrownBy(() -> service.verifyCode(request("000000"))).isInstanceOf(CustomException.class);
    }

    private void assertRefused() {
        assertThatThrownBy(() -> service.consumeVerifiedEmail(EMAIL))
                .isInstanceOf(CustomException.class)
                .hasMessageContaining("이메일 인증이 필요합니다");
    }

    private EmailVerification stored(boolean verified, int minutesLeft) {
        EmailVerification row = EmailVerification.builder().email(EMAIL).code("123456")
                .verified(verified).expiresAt(LocalDateTime.now().plusMinutes(minutesLeft)).build();
        when(repository.findByEmail(EMAIL)).thenReturn(Optional.of(row));
        return row;
    }

    private EmailCodeVerifyRequestDto request(String code) {
        EmailCodeVerifyRequestDto dto = new EmailCodeVerifyRequestDto();
        dto.setEmail(EMAIL);
        dto.setCode(code);
        return dto;
    }
}
