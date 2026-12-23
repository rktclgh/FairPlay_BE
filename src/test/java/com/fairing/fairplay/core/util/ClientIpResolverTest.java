package com.fairing.fairplay.core.util;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;

class ClientIpResolverTest {

    @Test
    void usesAddressAppendedByHostNginxAndIgnoresSpoofedPrefix() {
        // 클라이언트 위조값, host nginx가 붙인 실제 IP, 컨테이너 nginx가 붙인 루프백
        MockHttpServletRequest request = request("127.0.0.1", "1.2.3.4, 203.0.113.9, 127.0.0.1");
        request.addHeader("X-Real-IP", "127.0.0.1");

        assertThat(ClientIpResolver.resolve(request)).isEqualTo("203.0.113.9");
    }

    @Test
    void ignoresForwardedHeaderOnDirectConnection() {
        assertThat(ClientIpResolver.resolve(request("198.51.100.7", "1.2.3.4"))).isEqualTo("198.51.100.7");
    }

    @Test
    void fallsBackToPeerWhenHeaderIsMissingOrMalformed() {
        assertThat(ClientIpResolver.resolve(request("127.0.0.1", null))).isEqualTo("127.0.0.1");
        assertThat(ClientIpResolver.resolve(request("127.0.0.1", "1.2.3.4, evil.example, 127.0.0.1")))
                .isEqualTo("127.0.0.1");
    }

    @Test
    void groupsIpv6BySlash64() {
        assertThat(ClientIpResolver.rateLimitKey("2001:db8:1:2:aaaa::1"))
                .isEqualTo(ClientIpResolver.rateLimitKey("2001:db8:1:2:bbbb::2"))
                .isNotEqualTo(ClientIpResolver.rateLimitKey("2001:db8:1:3::1"));
        assertThat(ClientIpResolver.rateLimitKey("203.0.113.9")).isEqualTo("203.0.113.9");
    }

    private MockHttpServletRequest request(String remoteAddr, String forwardedFor) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr(remoteAddr);
        if (forwardedFor != null) {
            request.addHeader("X-Forwarded-For", forwardedFor);
        }
        return request;
    }
}
