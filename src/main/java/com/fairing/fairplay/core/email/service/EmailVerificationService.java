package com.fairing.fairplay.core.email.service;

import com.fairing.fairplay.common.exception.CustomException;
import com.fairing.fairplay.core.email.dto.EmailVerificationRequestDto;
import com.fairing.fairplay.core.email.dto.EmailCodeVerifyRequestDto;
import com.fairing.fairplay.core.email.entity.EmailVerification;
import com.fairing.fairplay.core.email.repository.EmailVerificationRepository;
import com.fairing.fairplay.core.email.entity.EmailServiceFactory;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Random;

@Service
@RequiredArgsConstructor
@Slf4j
public class EmailVerificationService {
    // 인증 후 가입을 마칠 때까지 허용하는 시간
    private static final long VERIFIED_VALID_MINUTES = 30;

    private final EmailVerificationRepository verificationRepository;
    private final EmailServiceFactory emailServiceFactory; // 변경

    // 인증코드 생성 및 메일 전송
    public void sendVerificationCode(EmailVerificationRequestDto dto) {
        String code = generateCode();
        LocalDateTime expiresAt = LocalDateTime.now().plusMinutes(5);

        EmailVerification entity = EmailVerification.builder()
                .email(dto.getEmail())
                .code(code)
                .expiresAt(expiresAt)
                .verified(false)
                .build();
        verificationRepository.save(entity);

        log.info("[이메일 인증] 인증코드 발송 - email={}", dto.getEmail());

        // 책임 분리: email 모듈에서 인증 메일 발송
        emailServiceFactory.getService(EmailServiceFactory.EmailType.VERIFICATION)
                .send(dto.getEmail(), code);
    }

    // 인증코드 검증
    @Transactional
    public void verifyCode(EmailCodeVerifyRequestDto dto) {
        EmailVerification entity = verificationRepository.findByEmail(dto.getEmail())
                .orElseThrow(() -> new CustomException(HttpStatus.NOT_FOUND, "인증 요청을 찾을 수 없습니다."));

        if (entity.getExpiresAt().isBefore(LocalDateTime.now())) {
            throw new CustomException(HttpStatus.GONE, "인증 코드가 만료되었습니다. 다시 요청해주세요.");
        }

        if (!entity.getCode().equals(dto.getCode())) {
            throw new CustomException(HttpStatus.BAD_REQUEST, "인증번호가 일치하지 않습니다.");
        }

        if (entity.getVerified()) {
            return; // 이미 인증됨
        }

        entity.setVerified(true);
        entity.setExpiresAt(LocalDateTime.now().plusMinutes(VERIFIED_VALID_MINUTES));
        verificationRepository.save(entity);
        log.info("[이메일 인증] {} 인증 성공", dto.getEmail());
    }

    // 회원가입 시 인증 완료 여부를 확인하고, 재사용되지 않도록 인증 기록을 소비한다.
    @Transactional
    public void consumeVerifiedEmail(String email) {
        EmailVerification entity = verificationRepository.findByEmail(email)
                .filter(verification -> Boolean.TRUE.equals(verification.getVerified()))
                .filter(verification -> verification.getExpiresAt().isAfter(LocalDateTime.now()))
                .orElseThrow(() -> new CustomException(HttpStatus.BAD_REQUEST, "이메일 인증이 필요합니다. 인증을 다시 진행해주세요."));
        verificationRepository.delete(entity);
    }

    private String generateCode() {
        java.security.SecureRandom random = new java.security.SecureRandom();
        int num = 100000 + random.nextInt(900000); // 6자리
        return String.valueOf(num);
    }
}
