package com.fairing.fairplay.statistics.repository.sessionstats;

import com.fairing.fairplay.statistics.entity.reservation.EventSessionStatistics;
import com.fairing.fairplay.reservation.entity.QReservation;
import com.fairing.fairplay.reservation.entity.QReservationStatusCode;
import com.fairing.fairplay.attendee.entity.QAttendee;
import com.fairing.fairplay.ticket.entity.QScheduleTicket;
import com.fairing.fairplay.ticket.entity.QTicket;
import com.fairing.fairplay.ticket.entity.QEventSchedule;
import com.querydsl.core.Tuple;
import com.querydsl.core.types.dsl.BooleanExpression;
import com.querydsl.jpa.impl.JPAQueryFactory;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

@Repository
@RequiredArgsConstructor
public class SessionStatsCustomRepositoryImpl implements SessionStatsCustomRepository {

        private final JPAQueryFactory queryFactory;

        @Override
        public List<EventSessionStatistics> calculate(LocalDate targetDate) {
                QReservation r = QReservation.reservation;
                QReservationStatusCode statusCode = QReservationStatusCode.reservationStatusCode;
                QAttendee a = QAttendee.attendee;
                QTicket t = QTicket.ticket;
                QEventSchedule s = QEventSchedule.eventSchedule;
                QScheduleTicket st = QScheduleTicket.scheduleTicket;

                // between은 다음 날 0시를 포함해 자정 예약이 이틀에 걸쳐 집계되므로 반열린 구간을 쓴다
                BooleanExpression reservedOnTargetDate = r.createdAt.goe(targetDate.atStartOfDay())
                                .and(r.createdAt.lt(targetDate.plusDays(1).atStartOfDay()));

                // 1. 예약/취소 집계
                List<Tuple> reservationResults = queryFactory
                                .select(r.event.eventId, r.schedule.scheduleId, t.ticketId, t.name, statusCode.code,
                                                r.count(), s.startTime, s.endTime, st.remainingStock)
                                .from(r)
                                .join(statusCode).on(r.reservationStatusCode.id.eq(statusCode.reservationStatusCode.id))
                                .join(t).on(r.ticket.ticketId.eq(t.ticketId))
                                .join(s).on(r.schedule.scheduleId.eq(s.scheduleId))
                                .join(st).on(r.schedule.scheduleId.eq(st.eventSchedule.scheduleId)
                                                .and(r.ticket.ticketId.eq(st.ticket.ticketId)))
                                .where(reservedOnTargetDate)
                                .groupBy(r.event.eventId, r.schedule.scheduleId, t.ticketId, t.name, statusCode.code,
                                                s.startTime, s.endTime, st.remainingStock)
                                .fetch();

                // 2. 체크인 집계. 체크인된 예약은 모두 1번 결과에도 있다
                List<Tuple> checkinResults = queryFactory
                                .select(r.event.eventId, r.schedule.scheduleId, t.name, a.count())
                                .from(a)
                                .join(r).on(a.reservation.eq(r))
                                .join(t).on(r.ticket.ticketId.eq(t.ticketId))
                                .where(a.status.isTrue().and(reservedOnTargetDate))
                                .groupBy(r.event.eventId, r.schedule.scheduleId, t.name)
                                .fetch();

                Map<SessionTicketKey, EventSessionStatistics> stats = new LinkedHashMap<>();
                // 같은 티켓이 예약 상태별로 여러 행 나오므로 재고는 티켓마다 한 번만 더한다
                Set<List<Long>> stockCounted = new HashSet<>();

                // 예약/취소 수 반영. 이름이 같은 티켓은 한 행으로 합친다
                for (Tuple row : reservationResults) {
                        Long eventId = row.get(r.event.eventId);
                        Long sessionId = row.get(r.schedule.scheduleId);
                        String ticketName = row.get(t.name);
                        int count = row.get(r.count()).intValue();

                        EventSessionStatistics stat = stats.computeIfAbsent(
                                        new SessionTicketKey(eventId, sessionId, ticketName),
                                        key -> EventSessionStatistics.builder()
                                                        .eventId(eventId)
                                                        .sessionId(sessionId)
                                                        .ticketType(ticketName)
                                                        .statDate(targetDate)
                                                        .startTime(row.get(s.startTime))
                                                        .endTime(row.get(s.endTime))
                                                        .createdAt(LocalDateTime.now())
                                                        .build());

                        switch (row.get(statusCode.code)) {
                                case "CONFIRMED" -> stat.setReservations(stat.getReservations() + count);
                                case "CANCELLED", "REFUNDED" -> stat.setCancellations(stat.getCancellations() + count);
                        }

                        Integer stock = row.get(st.remainingStock);
                        if (stock != null && stockCounted.add(List.of(sessionId, row.get(t.ticketId)))) {
                                stat.setStock(stat.getStock() == null ? stock : stat.getStock() + stock);
                        }
                }

                // 체크인 수 반영
                for (Tuple row : checkinResults) {
                        EventSessionStatistics stat = stats.get(new SessionTicketKey(
                                        row.get(r.event.eventId), row.get(r.schedule.scheduleId), row.get(t.name)));
                        if (stat != null) {
                                stat.setCheckins(row.get(a.count()).intValue());
                        }
                }

                // 노쇼 계산
                stats.values().forEach(stat -> stat.setNoShows(
                                Math.max(stat.getReservations() - stat.getCheckins(), 0)));

                return new ArrayList<>(stats.values());
        }

        private record SessionTicketKey(Long eventId, Long sessionId, String ticketName) {
        }
}
