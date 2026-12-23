package com.fairing.fairplay.core.util;

import com.fairing.fairplay.common.exception.CustomException;
import org.springframework.http.HttpStatus;

import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 업로드 허용 목록. nginx가 /uploads/를 확장자 기준 MIME으로 같은 출처에서 서빙하므로
 * 스크립트가 실행될 수 있는 형식(svg, html, xml 등)은 받지 않는다.
 */
public final class UploadFilePolicy {

    private static final Set<String> IMAGE_EXTENSIONS =
            Set.of("jpg", "jpeg", "jfif", "png", "gif", "webp", "bmp", "avif", "heic", "heif");

    private static final Map<String, Set<String>> DOCUMENT_TYPES = Map.of(
            "pdf", Set.of("application/pdf"),
            "doc", Set.of("application/msword"),
            "docx", Set.of("application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
            "xls", Set.of("application/vnd.ms-excel"),
            "xlsx", Set.of("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
            "hwp", Set.of("application/x-hwp", "application/haansofthwp", "application/vnd.hancom.hwp"),
            "hwpx", Set.of("application/x-hwpx", "application/haansofthwpx", "application/vnd.hancom.hwpx",
                    "application/hwp+zip")
    );

    private UploadFilePolicy() {
    }

    /** 허용된 파일이면 저장에 사용할 ".확장자"를 돌려준다. */
    public static String requireAllowed(String fileName, String contentType) {
        String extension = extensionOf(fileName);
        String type = contentType == null ? "" : contentType.split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
        // 브라우저가 형식을 모르는 파일(hwp 등)은 빈 값이나 octet-stream으로 온다.
        boolean unknownType = type.isEmpty() || "application/octet-stream".equals(type);

        boolean allowed;
        if (IMAGE_EXTENSIONS.contains(extension)) {
            allowed = unknownType || (type.startsWith("image/") && !type.startsWith("image/svg"));
        } else {
            Set<String> documentTypes = DOCUMENT_TYPES.get(extension);
            allowed = documentTypes != null && (unknownType || documentTypes.contains(type));
        }
        if (!allowed) {
            throw new CustomException(HttpStatus.BAD_REQUEST, "허용되지 않는 파일 형식입니다.");
        }
        return "." + extension;
    }

    public static boolean isAllowedExtension(String fileName) {
        String extension = extensionOf(fileName);
        return IMAGE_EXTENSIONS.contains(extension) || DOCUMENT_TYPES.containsKey(extension);
    }

    private static String extensionOf(String fileName) {
        if (fileName == null || !fileName.contains(".")) {
            return "";
        }
        return fileName.substring(fileName.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
    }
}
