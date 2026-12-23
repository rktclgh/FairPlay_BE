package com.fairing.fairplay.core.util;

import com.fairing.fairplay.booth.dto.BoothExperienceQueueStatusDto;
import com.fairing.fairplay.booth.dto.BoothExperienceReservationResponseDto;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PersonalDataMaskerTest {

    @Test
    void masksNameAndEmail() {
        assertThat(PersonalDataMasker.maskName("홍길동")).isEqualTo("홍**");
        assertThat(PersonalDataMasker.maskEmail("hong@example.com")).isEqualTo("h***@example.com");
        assertThat(PersonalDataMasker.maskEmail("kakao_123")).isEqualTo("***");
        assertThat(PersonalDataMasker.maskEmail(null)).isNull();
    }

    @Test
    void queueStatusExposesCountsOnly() {
        List<BoothExperienceReservationResponseDto> reservations =
                List.of("WAITING", "READY", "IN_PROGRESS", "COMPLETED", "CANCELLED").stream()
                        .map(code -> BoothExperienceReservationResponseDto.builder()
                                .userId(1L).userName("홍길동").statusCode(code).build())
                        .toList();

        assertThat(BoothExperienceQueueStatusDto.of(5L, reservations))
                .isEqualTo(new BoothExperienceQueueStatusDto(5L, 1, 2));
        assertThat(Arrays.stream(BoothExperienceQueueStatusDto.class.getRecordComponents()).map(c -> c.getName()))
                .containsExactly("experienceId", "currentParticipants", "waitingCount");
    }
}
