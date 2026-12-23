package com.fairing.fairplay.core.util;

import jakarta.servlet.http.HttpServletRequest;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;

/**
 * nginx 뒤에서 실제 클라이언트 IP를 구한다.
 *
 * 운영 경로는 Cloudflare -> host nginx -> 컨테이너 nginx(127.0.0.1:18083) -> 앱(127.0.0.1:18082)이고
 * 두 nginx 모두 X-Forwarded-For 끝에 자기가 본 주소를 덧붙인다. 앞쪽 값은 클라이언트가 위조할 수 있으므로
 * 오른쪽부터 읽어 루프백(우리 nginx)을 건너뛴 첫 번째 주소만 신뢰한다.
 * X-Real-IP는 컨테이너 nginx가 127.0.0.1로 덮어쓰기 때문에 사용하지 않는다.
 */
public final class ClientIpResolver {

    private static final Pattern IP_LITERAL = Pattern.compile("[0-9a-fA-F:.]{2,45}");

    private ClientIpResolver() {
    }

    public static String resolve(HttpServletRequest request) {
        String remoteAddr = request.getRemoteAddr();
        InetAddress peer = parse(remoteAddr);
        if (peer == null || !peer.isLoopbackAddress()) {
            // 프록시를 거치지 않은 직접 연결이면 헤더를 믿지 않는다.
            return remoteAddr;
        }

        List<String> hops = new ArrayList<>();
        for (String header : Collections.list(request.getHeaders("X-Forwarded-For"))) {
            Collections.addAll(hops, header.split(","));
        }
        for (int i = hops.size() - 1; i >= 0; i--) {
            InetAddress hop = parse(hops.get(i).trim());
            if (hop == null) {
                break;
            }
            if (!hop.isLoopbackAddress()) {
                return hop.getHostAddress();
            }
        }
        return remoteAddr;
    }

    static InetAddress parse(String value) {
        // 숫자 리터럴만 허용해 DNS 조회가 일어나지 않게 한다.
        if (value == null || !IP_LITERAL.matcher(value).matches()
                || (!value.contains(":") && !value.matches("\\d{1,3}(\\.\\d{1,3}){3}"))) {
            return null;
        }
        try {
            return InetAddress.getByName(value);
        } catch (UnknownHostException e) {
            return null;
        }
    }

    /** IPv6는 한 사용자가 /64 전체를 쓸 수 있으므로 앞 64비트만 식별자로 쓴다. */
    public static String rateLimitKey(String ip) {
        InetAddress address = parse(ip);
        if (address == null || address.getAddress().length != 16) {
            return ip;
        }
        byte[] bytes = address.getAddress();
        StringBuilder prefix = new StringBuilder();
        for (int i = 0; i < 8; i++) {
            prefix.append(String.format("%02x", bytes[i]));
        }
        return prefix.append("::/64").toString();
    }
}
