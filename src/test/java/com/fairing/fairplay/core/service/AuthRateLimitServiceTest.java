package com.fairing.fairplay.core.service;

import com.fairing.fairplay.common.exception.CustomException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.http.HttpStatus;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AuthRateLimitServiceTest {

    private final StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
    private final Map<String, Long> counters = new HashMap<>();
    private final AuthRateLimitService service = new AuthRateLimitService(redisTemplate);

    @BeforeEach
    void setUp() {
        when(redisTemplate.execute(any(RedisScript.class), anyList(), any(Object[].class)))
                .thenAnswer(invocation -> {
                    List<String> keys = invocation.getArgument(1);
                    return counters.merge(keys.get(0), 1L, Long::sum);
                });
        when(redisTemplate.delete(anyString()))
                .thenAnswer(invocation -> counters.remove(invocation.<String>getArgument(0)) != null);
    }

    @Test
    void blocksLoginAttemptsAgainstOneEmailEvenFromManyIps() {
        for (int i = 0; i < 10; i++) {
            service.checkLogin("victim@example.test", "203.0.113." + i);
        }

        assertTooMany(() -> service.checkLogin("VICTIM@example.test ", "198.51.100.1"));
        assertThatCode(() -> service.checkLogin("other@example.test", "198.51.100.1")).doesNotThrowAnyException();
    }

    @Test
    void blocksOneIpTryingManyEmails() {
        for (int i = 0; i < 60; i++) {
            service.checkLogin("user" + i + "@example.test", "203.0.113.1");
        }

        assertTooMany(() -> service.checkLogin("next@example.test", "203.0.113.1"));
    }

    @Test
    void successfulLoginClearsEmailCounter() {
        for (int round = 0; round < 3; round++) {
            for (int i = 0; i < 9; i++) {
                service.checkLogin("user@example.test", "203.0.113.1");
            }
            service.resetLogin("user@example.test");
        }
    }

    @Test
    void limitsCodeSendVerifyAndForgotPassword() {
        repeat(5, () -> service.checkCodeSend("a@example.test", "203.0.113.1"));
        assertTooMany(() -> service.checkCodeSend("a@example.test", "203.0.113.2"));

        repeat(10, () -> service.checkCodeVerify("a@example.test", "203.0.113.1"));
        assertTooMany(() -> service.checkCodeVerify("a@example.test", "203.0.113.2"));

        repeat(3, () -> service.checkForgotPassword("a@example.test", "203.0.113.1"));
        assertTooMany(() -> service.checkForgotPassword("a@example.test", "203.0.113.2"));
    }

    @Test
    void doesNotStoreRawEmailInRedisKeys() {
        service.checkLogin("victim@example.test", "203.0.113.1");

        assertThat(counters.keySet()).noneMatch(key -> key.contains("victim"));
    }

    private void repeat(int times, Runnable action) {
        for (int i = 0; i < times; i++) {
            action.run();
        }
    }

    private void assertTooMany(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(CustomException.class,
                e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS));
    }
}
