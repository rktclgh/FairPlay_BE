package com.fairing.fairplay.statistics.service.reservation;

import java.time.LocalDate;
import java.time.LocalTime;

/**
 * 조회 기간의 집계 행을 회차 하나로 합친 결과
 *
 * @param scheduleDate 회차가 열리는 날짜. 일정이 삭제됐으면 null
 * @param ticketNames  예약된 티켓 이름을 쉼표로 이은 값
 * @param stock        티켓별 최신 재고의 합
 */
record SessionStatsSummary(
        Long sessionId,
        LocalDate scheduleDate,
        LocalTime startTime,
        String ticketNames,
        int reservations,
        int cancellations,
        int checkins,
        int noShows,
        int stock) {
}
