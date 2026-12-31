package com.fairing.fairplay.core.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** 코드, 설정, 메일 템플릿이 현재 서비스 주소만 쓰는지 확인한다. */
class SiteAddressTest {

    /** 배포할 때 프런트엔드 빌드 결과가 들어가는 폴더라 이 저장소의 소스가 아니다. */
    private static final Path FRONTEND_BUILD = Path.of("src/main/resources/static");

    private static final List<String> OLD_ADDRESSES = List.of("fair-play.ink", "support@fairplay.com");

    @Test
    void sourcesAndTemplatesUseOnlyOurOwnAddress() throws IOException {
        assertThat(filesMentioning(Path.of("src/main"))).isEmpty();
        assertThat(filesMentioning(Path.of("user-templates"))).isEmpty();
    }

    private static List<Path> filesMentioning(Path root) throws IOException {
        try (Stream<Path> files = Files.walk(root)) {
            return files.filter(Files::isRegularFile)
                    .filter(file -> !file.startsWith(FRONTEND_BUILD))
                    .filter(SiteAddressTest::mentionsOtherDomain).toList();
        }
    }

    private static boolean mentionsOtherDomain(Path file) {
        try {
            String text = new String(Files.readAllBytes(file), StandardCharsets.ISO_8859_1);
            return OLD_ADDRESSES.stream().anyMatch(text::contains);
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }
}
