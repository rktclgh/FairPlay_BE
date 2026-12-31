package com.fairing.fairplay.booth.service;

import com.fairing.fairplay.common.exception.CustomException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;

/**
 * 승인 이메일의 부스 취소 링크에 넣는 서명 토큰. 형식은 {@code 만료시각(epoch초).HMAC-SHA256}이다.
 * JWT 서명 키를 그대로 쓰지 않고 용도별로 파생한 키를 사용해 로그인 토큰과 섞이지 않게 한다.
 */
@Component
public class BoothCancelTokenService {

    private static final String HMAC_ALGORITHM = "HmacSHA256";
    private static final String PURPOSE = "fairplay:booth-cancel:v1";

    private final byte[] key;
    private final String baseUrl;
    private final Duration validity;
    private final Clock clock;

    @Autowired
    public BoothCancelTokenService(
            @Value("${jwt.secret}") String secret,
            @Value("${app.base-url:https://fairplay.rktclgh.site}") String baseUrl,
            @Value("${booth.cancel.token-validity-days:30}") long validityDays) {
        this(secret, baseUrl, Duration.ofDays(validityDays), Clock.systemUTC());
    }

    BoothCancelTokenService(String secret, String baseUrl, Duration validity, Clock clock) {
        this.key = hmac(secret.getBytes(StandardCharsets.UTF_8), PURPOSE);
        this.baseUrl = baseUrl.replaceAll("/+$", "");
        this.validity = validity;
        this.clock = clock;
    }

    public String createCancelUrl(Long applicationId) {
        return baseUrl + "/booth/cancel?applicationId=" + applicationId + "&token=" + createToken(applicationId);
    }

    public String createToken(Long applicationId) {
        long expiresAt = clock.instant().plus(validity).getEpochSecond();
        return expiresAt + "." + sign(applicationId, expiresAt);
    }

    /** 위조·만료·다른 신청의 토큰은 모두 같은 403으로 거부한다. */
    public void requireValid(Long applicationId, String token) {
        if (!isValid(applicationId, token)) {
            throw new CustomException(HttpStatus.FORBIDDEN, "유효하지 않거나 만료된 취소 링크입니다.");
        }
    }

    private boolean isValid(Long applicationId, String token) {
        int separator = token == null ? -1 : token.indexOf('.');
        if (applicationId == null || separator <= 0) {
            return false;
        }
        long expiresAt;
        try {
            expiresAt = Long.parseLong(token.substring(0, separator));
        } catch (NumberFormatException e) {
            return false;
        }
        boolean signatureMatches = MessageDigest.isEqual(
                sign(applicationId, expiresAt).getBytes(StandardCharsets.UTF_8),
                token.substring(separator + 1).getBytes(StandardCharsets.UTF_8));
        return signatureMatches && clock.instant().getEpochSecond() < expiresAt;
    }

    private String sign(Long applicationId, long expiresAt) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(hmac(key, applicationId + ":" + expiresAt));
    }

    private static byte[] hmac(byte[] key, String message) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(key, HMAC_ALGORITHM));
            return mac.doFinal(message.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("부스 취소 토큰 서명에 실패했습니다.", e);
        }
    }
}
