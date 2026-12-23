package com.fairing.fairplay.core.util;

import java.time.LocalDate;
import java.util.regex.Pattern;

public final class TempUploadKeyPolicy {

    public static final String PRIVATE_TEMP_PREFIX = "private/tmp/";
    public static final String PUBLIC_UPLOAD_PREFIX = "uploads/";

    private static final String LEGACY_TEMP_DIRECTORY_PREFIX = "uploads/temp/";
    private static final Pattern LEGACY_TMP_DATE_PATTERN = Pattern.compile("^uploads/tmp\\d{4}-\\d{2}-\\d{2}/.+");

    private static final Pattern MOVABLE_TEMP_KEY_PATTERN = Pattern.compile(
            "^(?:private/tmp/\\d{4}-\\d{2}-\\d{2}|uploads/temp(?:/\\d{4}-\\d{2}-\\d{2})?|uploads/tmp\\d{4}-\\d{2}-\\d{2})/[A-Za-z0-9_-]+\\.[A-Za-z0-9]+$");

    private TempUploadKeyPolicy() {
    }

    public static String newPrivateTempPrefix() {
        return PRIVATE_TEMP_PREFIX + LocalDate.now() + "/";
    }

    public static boolean isTemporaryUploadKey(String key) {
        String normalizedKey = normalizeKey(key);
        return normalizedKey.startsWith(PRIVATE_TEMP_PREFIX)
                || normalizedKey.startsWith(LEGACY_TEMP_DIRECTORY_PREFIX)
                || LEGACY_TMP_DATE_PATTERN.matcher(normalizedKey).matches();
    }

    /**
     * 클라이언트가 보낸 키를 영구 저장으로 옮겨도 되는지 확인한다.
     * 접두어만 보면 "private/tmp/../../uploads/..."처럼 남의 영구 파일을 가리킬 수 있어 전체 형식을 검사한다.
     */
    public static boolean isMovableTempKey(String key) {
        return key != null && MOVABLE_TEMP_KEY_PATTERN.matcher(key).matches();
    }

    public static boolean isBlockedPublicUploadKey(String key) {
        return isTemporaryUploadKey(key);
    }

    public static String normalizeKey(String key) {
        if (key == null) {
            return "";
        }

        String normalizedKey = key.replace('\\', '/');
        while (normalizedKey.startsWith("/")) {
            normalizedKey = normalizedKey.substring(1);
        }
        return normalizedKey;
    }
}
