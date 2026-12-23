package com.fairing.fairplay.booth.service;

import com.fairing.fairplay.common.exception.CustomException;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BoothCancelTokenServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-23T00:00:00Z");

    @Test
    void tokenIsValidOnlyForItsApplicationAndUntilExpiry() {
        String token = service("secret", NOW).createToken(7L);

        assertThatCode(() -> service("secret", NOW.plus(Duration.ofDays(29))).requireValid(7L, token))
                .doesNotThrowAnyException();
        assertRefused(service("secret", NOW), 8L, token);
        assertRefused(service("secret", NOW.plus(Duration.ofDays(30))), 7L, token);
        assertRefused(service("other-secret", NOW), 7L, token);
    }

    @Test
    void extendingTheExpiryInvalidatesTheSignature() {
        String token = service("secret", NOW).createToken(7L);
        String forged = NOW.plus(Duration.ofDays(3650)).getEpochSecond() + token.substring(token.indexOf('.'));

        assertRefused(service("secret", NOW), 7L, forged);
    }

    @Test
    void malformedTokensAreRefused() {
        for (String token : new String[] {null, "", ".", "abc", "abc.def", "123", "123."}) {
            assertRefused(service("secret", NOW), 7L, token);
        }
    }

    @Test
    void cancelUrlCarriesApplicationIdAndToken() {
        BoothCancelTokenService service = service("secret", NOW);

        assertThat(service.createCancelUrl(7L))
                .isEqualTo("https://example.com/booth/cancel?applicationId=7&token=" + service.createToken(7L));
    }

    private static void assertRefused(BoothCancelTokenService service, Long applicationId, String token) {
        assertThatThrownBy(() -> service.requireValid(applicationId, token)).isInstanceOf(CustomException.class);
    }

    private static BoothCancelTokenService service(String secret, Instant now) {
        return new BoothCancelTokenService(
                secret, "https://example.com/", Duration.ofDays(30), Clock.fixed(now, ZoneOffset.UTC));
    }
}
