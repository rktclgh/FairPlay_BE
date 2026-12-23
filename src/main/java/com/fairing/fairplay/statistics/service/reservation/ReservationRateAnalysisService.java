package com.fairing.fairplay.statistics.service.reservation;

import com.fairing.fairplay.statistics.dto.reservation.*;
import com.fairing.fairplay.statistics.repository.ticketstats.EventTicketStatisticsRepository;
import com.fairing.fairplay.statistics.repository.ticketstats.TicketStatsCustomRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.List;

@Service
public class ReservationRateAnalysisService {

        private final EventTicketStatisticsRepository eventTicketStatisticsRepository;
        private final SessionStatsReader sessionStatsReader;
        private final TicketStatsCustomRepository ticketStatsCustomRepository;

        public ReservationRateAnalysisService(
                EventTicketStatisticsRepository eventTicketStatisticsRepository,
                SessionStatsReader sessionStatsReader,
                @Qualifier("ticketStatsCustomRepositoryImpl") TicketStatsCustomRepository ticketStatsCustomRepository) {
                this.eventTicketStatisticsRepository = eventTicketStatisticsRepository;
                this.sessionStatsReader = sessionStatsReader;
                this.ticketStatsCustomRepository = ticketStatsCustomRepository;
        }

        public ReservationRateAnalysisDto reservationRateAnalysisDashboard(Long eventId, LocalDate start,
                        LocalDate end) {

                // 회차별 예약 통계
                List<ReservationRateBySessionDto> sessionStats = sessionStatsReader
                                .findBySession(eventId, start, end).stream()
                                .map(s -> {
                                        int reservationCount = Math.max(0, s.reservations() - s.cancellations());
                                        int stock = s.stock();
                                        double rate = (stock > 0) ? (reservationCount * 100.0) / stock : 0.0;

                                        return ReservationRateBySessionDto.builder()
                                                        .scheduleId(s.sessionId())
                                                        .date(s.scheduleDate())
                                                        .startTime(s.startTime())
                                                        .reservation(reservationCount)
                                                        .stock(stock)
                                                        .reservationRate(rate) // 계산된 예매율 세팅
                                                        .build();
                                })
                                .toList();
                // 예매율 분석 개요
                int totalStock = sessionStats.stream()
                                .mapToInt(ReservationRateBySessionDto::getStock)
                                .sum();

                int totalReservations = sessionStats.stream()
                                .mapToInt(ReservationRateBySessionDto::getReservation)
                                .sum();

                double averageReservationRate = sessionStats.stream()
                                .filter(dto -> dto.getStock() > 0)
                                .mapToDouble(dto -> (double) dto.getReservation() / dto.getStock())
                                .average()
                                .orElse(0.0) * 100;

                ReservationRateSummaryDto summary = ReservationRateSummaryDto.builder()
                                .totalTicket(totalStock)
                                .totalReservation(totalReservations)
                                .averageReservationRate(averageReservationRate)
                                .build();

                List<ReservationRateByTicketTypeDto> ticketTypeStats = eventTicketStatisticsRepository
                                .findByEventIdAndStatDateBetween(eventId, start, end).stream()
                                .map(t -> {
                                        Integer res = t.getReservations();
                                        Integer stockVal = t.getStock();
                                        int reservation = Math.max(0, res == null ? 0 : res);
                                        int stock = stockVal == null ? 0 : stockVal;
                                        double rate = (stock > 0) ? (reservation * 100.0) / stock : 0.0; // 퍼센트

                                        return ReservationRateByTicketTypeDto.builder()
                                                        .ticketType(t.getTicketType())
                                                        .reservation(reservation)
                                                        .stock(stock)
                                                        .reservationRate(rate)
                                                        .build();
                                })
                                .toList();

                return ReservationRateAnalysisDto.builder()
                                .summary(summary)
                                .sessionList(sessionStats)
                                .ticketList(ticketTypeStats)
                                .build();
        }

        public List<HourlyReservationRateDto> getHourlyReservationRate(Long eventId, LocalDate startDate, LocalDate endDate) {
                return ticketStatsCustomRepository.calculateHourlyReservationRate(eventId, startDate, endDate);
        }

        public List<DailyReservationRateDto> getDailyReservationRate(Long eventId, LocalDate startDate, LocalDate endDate) {
                return ticketStatsCustomRepository.calculateDailyReservationRate(eventId, startDate, endDate);
        }

}
