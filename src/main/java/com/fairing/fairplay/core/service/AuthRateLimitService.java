package com.fairing.fairplay.core.service;

import com.fairing.fairplay.common.exception.CustomException;
import com.fairing.fairplay.core.util.ClientIpResolver;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;

/**
 * 인증 관련 공개 API의 시도 횟수를 Redis 고정 윈도우로 제한한다.
 */
@Service
@RequiredArgsConstructor
public class AuthRateLimitService {

    private static final String KEY_PREFIX = "rate_limit:";

    // 첫 증가 때만 TTL을 걸어 차단 중 재시도가 윈도우를 늘리지 않게 한다.
    private static final DefaultRedisScript<Long> INCREMENT_SCRIPT = new DefaultRedisScript<>(
            """
            local count = redis.call('incr', KEYS[1])
            if count == 1 then
              redis.call('pexpire', KEYS[1], ARGV[1])
            end
            return count
            """,
            Long.class
    );

    private final StringRedisTemplate redisTemplate;

    enum Rule {
        LOGIN_EMAIL("login:email:", 10, Duration.ofMinutes(15)),
        LOGIN_IP("login:ip:", 60, Duration.ofMinutes(15)),
        CODE_SEND_EMAIL("code-send:email:", 5, Duration.ofMinutes(15)),
        CODE_SEND_IP("code-send:ip:", 20, Duration.ofHours(1)),
        CODE_VERIFY_EMAIL("code-verify:email:", 10, Duration.ofMinutes(15)),
        CODE_VERIFY_IP("code-verify:ip:", 60, Duration.ofMinutes(15)),
        FORGOT_PASSWORD_EMAIL("forgot-password:email:", 3, Duration.ofMinutes(30)),
        FORGOT_PASSWORD_IP("forgot-password:ip:", 10, Duration.ofHours(1));

        final String prefix;
        final int limit;
        final Duration window;

        Rule(String prefix, int limit, Duration window) {
            this.prefix = prefix;
            this.limit = limit;
            this.window = window;
        }
    }

    public void checkLogin(String email, String clientIp) {
        check(Rule.LOGIN_IP, ClientIpResolver.rateLimitKey(clientIp));
        check(Rule.LOGIN_EMAIL, emailKey(email));
    }

    public void resetLogin(String email) {
        redisTemplate.delete(key(Rule.LOGIN_EMAIL, emailKey(email)));
    }

    public void checkCodeSend(String email, String clientIp) {
        check(Rule.CODE_SEND_IP, ClientIpResolver.rateLimitKey(clientIp));
        check(Rule.CODE_SEND_EMAIL, emailKey(email));
    }

    public void checkCodeVerify(String email, String clientIp) {
        check(Rule.CODE_VERIFY_IP, ClientIpResolver.rateLimitKey(clientIp));
        check(Rule.CODE_VERIFY_EMAIL, emailKey(email));
    }

    public void checkForgotPassword(String email, String clientIp) {
        check(Rule.FORGOT_PASSWORD_IP, ClientIpResolver.rateLimitKey(clientIp));
        check(Rule.FORGOT_PASSWORD_EMAIL, emailKey(email));
    }

    private void check(Rule rule, String subject) {
        Long count = redisTemplate.execute(
                INCREMENT_SCRIPT,
                List.of(key(rule, subject)),
                String.valueOf(rule.window.toMillis())
        );
        if (count == null || count > rule.limit) {
            throw new CustomException(HttpStatus.TOO_MANY_REQUESTS, "요청이 너무 많습니다. 잠시 후 다시 시도해주세요.");
        }
    }

    private String key(Rule rule, String subject) {
        return KEY_PREFIX + rule.prefix + subject;
    }

    // 이메일 원문을 키에 남기지 않고 길이도 고정한다.
    private String emailKey(String email) {
        String normalized = email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(normalized.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
