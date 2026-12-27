package com.fairing.fairplay.core.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** 우리가 갖고 있지 않은 도메인이 코드, 설정, 메일 템플릿에 다시 들어오지 않게 막는다. */
class SiteAddressTest {

    private static final List<String> NOT_OURS = List.of("fair-play.ink", "support@fairplay.com");

    @Test
    void sourcesAndTemplatesUseOnlyOurOwnAddress() throws IOException {
        assertThat(filesMentioning(Path.of("src/main"))).isEmpty();
        assertThat(filesMentioning(Path.of("user-templates"))).isEmpty();
    }

    private static List<Path> filesMentioning(Path root) throws IOException {
        try (Stream<Path> files = Files.walk(root)) {
            return files.filter(Files::isRegularFile).filter(SiteAddressTest::mentionsOtherDomain).toList();
        }
    }

    private static boolean mentionsOtherDomain(Path file) {
        try {
            String text = new String(Files.readAllBytes(file), StandardCharsets.ISO_8859_1);
            return NOT_OURS.stream().anyMatch(text::contains);
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }
}
