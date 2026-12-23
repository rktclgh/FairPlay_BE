package com.fairing.fairplay.statistics.entity.reservation;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;

@Entity
@Table(name = "event_session_statistics", uniqueConstraints = @UniqueConstraint(
        name = "uk_event_session_stats_event_schedule_ticket_date",
        columnNames = { "event_id", "schedule_id", "ticket_type", "stat_date" }))
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class EventSessionStatistics {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "stats_session_id")
    private Long statsSessionId;

    @Column(name = "event_id", nullable = false)
    private Long eventId;

    @Column(name = "schedule_id", nullable = false)
    private Long sessionId;

    // 집계 대상 날짜(예약일). 회차가 열리는 날짜는 event_schedule에서 조회
    @Column(name = "stat_date", nullable = false)
    private LocalDate statDate;

    @Column(name = "start_time", nullable = false)
    private LocalTime startTime;

    @Column(name = "end_time", nullable = false)
    private LocalTime endTime;

    @Column(name = "ticket_type", nullable = false)
    private String ticketType;

    @Column(name = "reservations", nullable = false)
    @Builder.Default
    private Integer reservations = 0;

    @Column(name = "cancellations")
    @Builder.Default
    private Integer cancellations = 0;

    @Column(name = "checkins", nullable = false)
    @Builder.Default
    private Integer checkins = 0;

    @Column(name = "no_shows", nullable = false)
    @Builder.Default
    private Integer noShows = 0;

    private Integer stock;

    @Column(name = "created_at")
    private LocalDateTime createdAt;
}