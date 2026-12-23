package com.fairing.fairplay.booth.dto;

import java.util.List;

/**
 * 체험 대기열 현황. 예약자 정보 없이 인원 수만 내려준다.
 */
public record BoothExperienceQueueStatusDto(
        Long experienceId,
        long currentParticipants,
        long waitingCount
) {
    public static BoothExperienceQueueStatusDto of(
            Long experienceId, List<BoothExperienceReservationResponseDto> reservations) {
        return new BoothExperienceQueueStatusDto(
                experienceId,
                count(reservations, "IN_PROGRESS"),
                count(reservations, "WAITING") + count(reservations, "READY")
        );
    }

    private static long count(List<BoothExperienceReservationResponseDto> reservations, String statusCode) {
        return reservations.stream().filter(r -> statusCode.equals(r.getStatusCode())).count();
    }
}
