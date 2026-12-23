package com.fairing.fairplay.core.util;

import com.fairing.fairplay.common.exception.CustomException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class UploadFilePolicyTest {

    @ParameterizedTest
    @CsvSource({
            "a.svg,image/svg+xml", "a.html,text/html", "a.png,text/html", "a.png,image/svg+xml",
            "a.html,image/png", "a.pdf,text/html", "a.svg,application/octet-stream", "a.png.html,image/png",
            "a.xml,application/xml", "a.js,text/javascript", "noextension,image/png", "a.,image/png"
    })
    void rejectsActiveContentAndMismatchedTypes(String fileName, String contentType) {
        assertThatThrownBy(() -> UploadFilePolicy.requireAllowed(fileName, contentType))
                .isInstanceOf(CustomException.class);
    }

    @ParameterizedTest
    @CsvSource({
            "a.JPG,image/jpeg,.jpg", "a.png,image/png,.png", "a.gif,image/gif,.gif", "a.webp,image/webp,.webp",
            "a.pdf,application/pdf,.pdf", "a.doc,application/msword,.doc",
            "a.docx,application/vnd.openxmlformats-officedocument.wordprocessingml.document,.docx",
            "a.xlsx,application/vnd.openxmlformats-officedocument.spreadsheetml.sheet,.xlsx",
            "a.hwp,application/octet-stream,.hwp", "a.hwp,'',.hwp", "a.hwp,application/x-hwp,.hwp"
    })
    void acceptsTypesTheFrontendUploads(String fileName, String contentType, String extension) {
        assertThat(UploadFilePolicy.requireAllowed(fileName, contentType)).isEqualTo(extension);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "uploads/events/1/banner/a.png",
            "private/tmp/../../uploads/events/1/a.png",
            "private/tmp/2026-12-23/../../../uploads/events/1/a.png",
            "/private/tmp/2026-12-23/a.png",
            "private/tmp/2026-12-23/sub/a.png",
            "private/tmp/2026-12-23/a",
            ""
    })
    void rejectsKeysThatAreNotTemporaryUploads(String key) {
        assertThat(TempUploadKeyPolicy.isMovableTempKey(key)).isFalse();
    }

    @Test
    void acceptsIssuedAndLegacyTempKeys() {
        assertThat(TempUploadKeyPolicy.isMovableTempKey(
                TempUploadKeyPolicy.newPrivateTempPrefix() + "0b0e7a52-8f2c-4a55-9a0a-9d1f6a1f8f11.png")).isTrue();
        assertThat(TempUploadKeyPolicy.isMovableTempKey("uploads/tmp2026-05-18/a.png")).isTrue();
        assertThat(TempUploadKeyPolicy.isMovableTempKey("uploads/temp/2026-05-18/a.png")).isTrue();
        assertThat(TempUploadKeyPolicy.isMovableTempKey(null)).isFalse();
    }
}
