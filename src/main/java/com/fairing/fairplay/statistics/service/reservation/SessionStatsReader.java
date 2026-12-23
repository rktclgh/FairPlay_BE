package com.fairing.fairplay.statistics.service.reservation;

import com.fairing.fairplay.statistics.entity.reservation.EventSessionStatistics;
import com.fairing.fairplay.statistics.repository.sessionstats.EventSessionStatisticsRepository;
import com.fairing.fairplay.ticket.entity.EventSchedule;
import com.fairing.fairplay.ticket.repository.EventScheduleRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.ToIntFunction;
import java.util.stream.Collectors;

/**
 * 회차 통계는 회차·티켓·집계일마다 한 행이므로 화면에 내보내기 전에 회차별로 합친다
 */
@Component
@RequiredArgsConstructor
class SessionStatsReader {

    private final EventSessionStatisticsRepository sessionStatisticsRepository;
    private final EventScheduleRepository eventScheduleRepository;

    List<SessionStatsSummary> findBySession(Long eventId, LocalDate start, LocalDate end) {
        Map<Long, List<EventSessionStatistics>> rowsBySession = sessionStatisticsRepository
                .findByEventIdAndStatDateBetween(eventId, start, end).stream()
                .collect(Collectors.groupingBy(EventSessionStatistics::getSessionId));

        Map<Long, LocalDate> scheduleDates = eventScheduleRepository.findAllById(rowsBySession.keySet()).stream()
                .collect(Collectors.toMap(EventSchedule::getScheduleId, EventSchedule::getDate));

        return rowsBySession.entrySet().stream()
                .map(entry -> summarize(entry.getKey(), scheduleDates.get(entry.getKey()), entry.getValue()))
                .sorted(Comparator
                        .comparing(SessionStatsSummary::scheduleDate, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(SessionStatsSummary::startTime)
                        .thenComparing(SessionStatsSummary::sessionId))
                .toList();
    }

    private SessionStatsSummary summarize(Long sessionId, LocalDate scheduleDate, List<EventSessionStatistics> rows) {
        String ticketNames = rows.stream()
                .map(EventSessionStatistics::getTicketType)
                .distinct()
                .sorted()
                .collect(Collectors.joining(", "));

        return new SessionStatsSummary(
                sessionId,
                scheduleDate,
                rows.getFirst().getStartTime(),
                ticketNames,
                sum(rows, EventSessionStatistics::getReservations),
                sum(rows, row -> row.getCancellations() == null ? 0 : row.getCancellations()),
                sum(rows, EventSessionStatistics::getCheckins),
                sum(rows, EventSessionStatistics::getNoShows),
                latestStock(rows));
    }

    private int sum(List<EventSessionStatistics> rows, ToIntFunction<EventSessionStatistics> value) {
        return rows.stream().mapToInt(value).sum();
    }

    // 재고는 집계 시점의 값이라 날짜별로 더하면 중복된다. 티켓마다 가장 최근 값만 더한다
    private int latestStock(List<EventSessionStatistics> rows) {
        Map<String, Integer> stockByTicket = new HashMap<>();
        rows.stream()
                .filter(row -> row.getStock() != null)
                .sorted(Comparator.comparing(EventSessionStatistics::getStatDate))
                .forEach(row -> stockByTicket.put(row.getTicketType(), row.getStock()));
        return stockByTicket.values().stream().mapToInt(Integer::intValue).sum();
    }
}
