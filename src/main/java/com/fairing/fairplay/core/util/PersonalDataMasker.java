package com.fairing.fairplay.core.util;

/**
 * 비로그인 화면에 내려가는 개인정보 표시용 마스킹.
 */
public final class PersonalDataMasker {

    private PersonalDataMasker() {
    }

    /** 홍길동 -> 홍** */
    public static String maskName(String name) {
        if (name == null || name.isBlank()) {
            return name;
        }
        int first = name.offsetByCodePoints(0, 1);
        return name.substring(0, first) + "**";
    }

    /** hong@example.com -> h***@example.com */
    public static String maskEmail(String email) {
        if (email == null || email.isBlank()) {
            return email;
        }
        int at = email.lastIndexOf('@');
        if (at <= 0) {
            return "***";
        }
        return email.charAt(0) + "***" + email.substring(at);
    }
}
