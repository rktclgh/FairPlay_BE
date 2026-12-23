package com.fairing.fairplay.scheduler;

import com.fairing.fairplay.attendee.entity.Attendee;
import com.fairing.fairplay.event.entity.Event;
import com.fairing.fairplay.event.entity.EventDetail;
import com.fairing.fairplay.event.entity.EventStatusCode;
import com.fairing.fairplay.event.entity.EventVersion;
import com.fairing.fairplay.event.entity.MainCategory;
import com.fairing.fairplay.event.entity.RegionCode;
import com.fairing.fairplay.event.entity.SubCategory;
import com.fairing.fairplay.event.service.EventStatusScheduler;
import com.fairing.fairplay.qr.entity.QrTicket;
import com.fairing.fairplay.reservation.entity.Reservation;
import com.fairing.fairplay.reservation.entity.ReservationStatusCode;
import com.fairing.fairplay.settlement.entity.Settlement;
import com.fairing.fairplay.settlement.service.SettlementBatchService;
import com.fairing.fairplay.statistics.dto.reservation.EventDashboardStatsDto;
import com.fairing.fairplay.statistics.dto.reservation.ReservationRateAnalysisDto;
import com.fairing.fairplay.statistics.dto.reservation.ReservationRateBySessionDto;
import com.fairing.fairplay.statistics.dto.reservation.SessionStatsDto;
import com.fairing.fairplay.statistics.entity.reservation.EventSessionStatistics;
import com.fairing.fairplay.statistics.entity.reservation.EventTicketStatistics;
import com.fairing.fairplay.statistics.service.reservation.ReservationRateAnalysisService;
import com.fairing.fairplay.statistics.service.reservation.StatisticsService;
import com.fairing.fairplay.ticket.entity.EventSchedule;
import com.fairing.fairplay.ticket.entity.ScheduleTicket;
import com.fairing.fairplay.ticket.entity.ScheduleTicketId;
import com.fairing.fairplay.ticket.entity.Ticket;
import com.fairing.fairplay.ticket.entity.TypesEnum;
import com.fairing.fairplay.user.entity.Users;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.tuple;

/**
 * 야간 배치 회귀 테스트. 배치는 트랜잭션 밖(스케줄러 스레드)에서 시작하므로
 * 테스트 메서드에 @Transactional을 붙이지 않는다. 붙이면 self-invocation 문제가 가려진다.
 */
abstract class NightlyBatchTestSupport {

    @Autowired
    private EventStatusScheduler eventStatusScheduler;

    @Autowired
    private StatisticsService statisticsService;

    @Autowired
    private ReservationRateAnalysisService reservationRateAnalysisService;

    @Autowired
    private SettlementBatchService settlementBatchService;

    @Autowired
    private AttendeeScheduler attendeeScheduler;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Test
    void eventStatusBatchChangesStatusAndStoresReadableVersionSnapshot() {
        LocalDate today = LocalDate.now();
        Long endedEventId = transactionTemplate.execute(status ->
                persistEvent("종료된 행사", today.minusDays(10), today.minusDays(5)).getEventId());
        Long ongoingEventId = transactionTemplate.execute(status ->
                persistEvent("진행 중인 행사", today.minusDays(1), today.plusDays(1)).getEventId());

        eventStatusScheduler.updateEventStatuses();

        assertThat(findStatusCode(endedEventId)).isEqualTo("ENDED");
        assertThat(findStatusCode(ongoingEventId)).isEqualTo("ONGOING");

        List<EventVersion> versions = transactionTemplate.execute(status -> entityManager
                .createQuery("select v from EventVersion v where v.event.eventId = :eventId", EventVersion.class)
                .setParameter("eventId", endedEventId)
                .getResultList());
        assertThat(versions).hasSize(1);
        assertThat(versions.getFirst().getVersionNumber()).isEqualTo(1);
        assertThat(versions.getFirst().getSnapshotAsDto().getTitleKr()).isEqualTo("종료된 행사");
    }

    @Test
    void statisticsBatchMergesTicketsWithSameNameIntoOneRow() {
        LocalDate targetDate = LocalDate.of(2026, 12, 1);
        Long eventId = transactionTemplate.execute(status -> {
            Event event = persistEvent("통계 행사", targetDate, targetDate.plusDays(30));
            EventSchedule schedule = persistSchedule(event, targetDate.plusDays(10));
            Users user = persistUser();
            Ticket adult = persistTicket("일반권", 100);
            Ticket child = persistTicket("일반권", 50);
            Ticket vip = persistTicket("VIP", 10);
            persistReservation(event, schedule, adult, user, targetDate);
            persistReservation(event, schedule, adult, user, targetDate);
            persistReservation(event, schedule, child, user, targetDate);
            persistReservation(event, schedule, vip, user, targetDate);
            return event.getEventId();
        });

        statisticsService.runBatch(targetDate);

        List<EventTicketStatistics> stats = transactionTemplate.execute(status -> entityManager
                .createQuery("select s from EventTicketStatistics s where s.eventId = :eventId",
                        EventTicketStatistics.class)
                .setParameter("eventId", eventId)
                .getResultList());
        assertThat(stats)
                .extracting(EventTicketStatistics::getTicketType,
                        EventTicketStatistics::getReservations,
                        EventTicketStatistics::getStock,
                        EventTicketStatistics::getStatDate)
                .containsExactlyInAnyOrder(
                        tuple("일반권", 3, 150, targetDate),
                        tuple("VIP", 1, 10, targetDate));
    }

    // 배치는 하루의 모든 행사를 집계하므로 회차 통계 테스트는 서로 다른 날짜를 쓴다
    @Test
    void sessionStatisticsBatchStoresOneRowPerTicketType() {
        LocalDate targetDate = LocalDate.of(2026, 11, 1);
        EventSchedule schedule = transactionTemplate.execute(status -> {
            EventSchedule saved = persistSessionStatsSchedule(targetDate.plusDays(30));
            Users user = persistUser();
            Ticket adult = persistScheduleTicket(saved, "일반권", 100);
            Ticket vip = persistScheduleTicket(saved, "VIP", 10);
            persistReservation(saved.getEvent(), saved, adult, user, targetDate);
            persistReservation(saved.getEvent(), saved, adult, user, targetDate);
            persistReservation(saved.getEvent(), saved, vip, user, targetDate);
            return saved;
        });

        statisticsService.runBatch(targetDate);

        assertThat(findSessionStats(schedule))
                .extracting(EventSessionStatistics::getTicketType,
                        EventSessionStatistics::getReservations,
                        EventSessionStatistics::getStock,
                        EventSessionStatistics::getStatDate)
                .containsExactlyInAnyOrder(
                        tuple("일반권", 2, 100, targetDate),
                        tuple("VIP", 1, 10, targetDate));
    }

    @Test
    void sessionStatisticsBatchStoresSameScheduleOnDifferentDays() {
        LocalDate firstDate = LocalDate.of(2026, 11, 3);
        LocalDate secondDate = firstDate.plusDays(1);
        EventSchedule schedule = transactionTemplate.execute(status -> {
            EventSchedule saved = persistSessionStatsSchedule(firstDate.plusDays(30));
            Users user = persistUser();
            Ticket adult = persistScheduleTicket(saved, "일반권", 100);
            persistReservation(saved.getEvent(), saved, adult, user, firstDate);
            persistReservation(saved.getEvent(), saved, adult, user, secondDate);
            return saved;
        });

        statisticsService.runBatch(firstDate);
        statisticsService.runBatch(secondDate);

        assertThat(findSessionStats(schedule))
                .extracting(EventSessionStatistics::getStatDate, EventSessionStatistics::getReservations)
                .containsExactlyInAnyOrder(tuple(firstDate, 1), tuple(secondDate, 1));
    }

    @Test
    void sessionStatisticsBatchCountsMidnightReservationOnlyOnItsOwnDay() {
        LocalDate firstDate = LocalDate.of(2026, 11, 6);
        LocalDate secondDate = firstDate.plusDays(1);
        EventSchedule schedule = transactionTemplate.execute(status -> {
            EventSchedule saved = persistSessionStatsSchedule(firstDate.plusDays(30));
            Ticket adult = persistScheduleTicket(saved, "일반권", 100);
            persistReservation(saved.getEvent(), saved, adult, persistUser(), secondDate)
                    .setCreatedAt(secondDate.atStartOfDay());
            return saved;
        });

        statisticsService.runBatch(firstDate);
        statisticsService.runBatch(secondDate);

        assertThat(findSessionStats(schedule))
                .extracting(EventSessionStatistics::getStatDate, EventSessionStatistics::getReservations)
                .containsExactly(tuple(secondDate, 1));
    }

    @Test
    void sessionStatisticsBatchSumsTicketsWithSameName() {
        LocalDate targetDate = LocalDate.of(2026, 11, 9);
        EventSchedule schedule = transactionTemplate.execute(status -> {
            EventSchedule saved = persistSessionStatsSchedule(targetDate.plusDays(30));
            Users user = persistUser();
            Ticket adult = persistScheduleTicket(saved, "일반권", 100);
            Ticket child = persistScheduleTicket(saved, "일반권", 50);
            persistCheckedInAttendee(persistReservation(saved.getEvent(), saved, adult, user, targetDate));
            persistCheckedInAttendee(persistReservation(saved.getEvent(), saved, child, user, targetDate));
            persistReservation(saved.getEvent(), saved, child, user, targetDate);
            return saved;
        });

        statisticsService.runBatch(targetDate);

        assertThat(findSessionStats(schedule))
                .extracting(EventSessionStatistics::getReservations,
                        EventSessionStatistics::getStock,
                        EventSessionStatistics::getCheckins,
                        EventSessionStatistics::getNoShows)
                .containsExactly(tuple(3, 150, 2, 1));
    }

    @Test
    void reservationRateMergesSessionRowsUsingLatestStockAndScheduleDate() {
        LocalDate firstDate = LocalDate.of(2026, 11, 12);
        LocalDate scheduleDate = firstDate.plusDays(30);
        EventSchedule schedule = transactionTemplate.execute(status -> {
            EventSchedule saved = persistSessionStatsSchedule(scheduleDate);
            persistSessionStats(saved, "일반권", firstDate, 10, 2, 100);
            persistSessionStats(saved, "일반권", firstDate.plusDays(1), 20, 0, 140);
            persistSessionStats(saved, "VIP", firstDate, 4, 0, 60);
            return saved;
        });

        ReservationRateAnalysisDto result = reservationRateAnalysisService.reservationRateAnalysisDashboard(
                schedule.getEvent().getEventId(), firstDate, firstDate.plusDays(1));

        // 재고는 티켓별 최신 값만 더한다: 140 + 60
        assertThat(result.getSessionList())
                .extracting(ReservationRateBySessionDto::getScheduleId,
                        ReservationRateBySessionDto::getDate,
                        ReservationRateBySessionDto::getReservation,
                        ReservationRateBySessionDto::getStock,
                        ReservationRateBySessionDto::getReservationRate)
                .containsExactly(tuple(schedule.getScheduleId(), scheduleDate, 32, 200, 16.0));
        assertThat(result.getSummary().getTotalTicket()).isEqualTo(200);
        assertThat(result.getSummary().getTotalReservation()).isEqualTo(32);
        assertThat(result.getSummary().getAverageReservationRate()).isEqualTo(16.0);
    }

    @Test
    void dashboardMergesSessionRowsAndShowsScheduleDate() {
        LocalDate firstDate = LocalDate.of(2026, 11, 15);
        LocalDate scheduleDate = firstDate.plusDays(30);
        EventSchedule schedule = transactionTemplate.execute(status -> {
            EventSchedule saved = persistSessionStatsSchedule(scheduleDate);
            persistSessionStats(saved, "일반권", firstDate, 10, 2, 100);
            persistSessionStats(saved, "일반권", firstDate.plusDays(1), 20, 1, 100);
            persistSessionStats(saved, "VIP", firstDate, 4, 0, 60);
            return saved;
        });

        EventDashboardStatsDto result = statisticsService.getDashboardStats(
                schedule.getEvent().getEventId(), firstDate, firstDate.plusDays(1));

        assertThat(result.getSessionStats())
                .extracting(SessionStatsDto::getSessionId,
                        SessionStatsDto::getStatDate,
                        SessionStatsDto::getStartTime,
                        SessionStatsDto::getSessionName,
                        SessionStatsDto::getReservations,
                        SessionStatsDto::getCancellations)
                .containsExactly(tuple(schedule.getScheduleId(), scheduleDate, LocalTime.of(10, 0),
                        "VIP, 일반권", 34, 3));
    }

    @Test
    void settlementBatchSkipsEventThatAlreadyHasSeveralSettlements() {
        LocalDate today = LocalDate.now();
        Event event = transactionTemplate.execute(status -> {
            Event settledEvent = persistEvent("이미 정산된 행사", today.minusDays(40), today.minusDays(30));
            persistSettlement(settledEvent);
            persistSettlement(settledEvent);
            return settledEvent;
        });

        assertThatCode(() -> settlementBatchService.processSettlementForEvent(event))
                .doesNotThrowAnyException();

        Long settlementCount = transactionTemplate.execute(status -> entityManager
                .createQuery("select count(s) from Settlement s where s.event.eventId = :eventId", Long.class)
                .setParameter("eventId", event.getEventId())
                .getSingleResult());
        assertThat(settlementCount).isEqualTo(2);
    }

    @Test
    void attendeeBatchAnonymizesOnlyExpiredAttendeesAndKeepsQrTickets() {
        LocalDate today = LocalDate.now();
        List<Long> expiredIds = transactionTemplate.execute(status ->
                persistAttendeesWithQrTicket(today.minusMonths(12).minusDays(1)));
        List<Long> retainedIds = transactionTemplate.execute(status ->
                persistAttendeesWithQrTicket(today.minusMonths(12)));

        attendeeScheduler.anonymizeOldAttendees();
        // 이미 익명화된 참석자가 있어도 다음 날 배치가 정상 동작해야 한다
        attendeeScheduler.anonymizeOldAttendees();

        assertThat(findAttendees(expiredIds))
                .hasSize(2)
                .allSatisfy(attendee -> {
                    assertThat(attendee.getName()).isEqualTo("익명");
                    assertThat(attendee.getPhone()).isEmpty();
                    assertThat(attendee.getEmail())
                            .isEqualTo("anonymized-" + attendee.getId() + "@anonymized.invalid");
                    assertThat(attendee.getBirth()).isNull();
                });
        assertThat(findAttendees(retainedIds))
                .hasSize(2)
                .allSatisfy(attendee -> {
                    assertThat(attendee.getName()).isEqualTo("홍길동");
                    assertThat(attendee.getPhone()).isEqualTo("010-1234-5678");
                    assertThat(attendee.getEmail()).endsWith("@example.com");
                    assertThat(attendee.getBirth()).isEqualTo(LocalDate.of(1990, 1, 1));
                });

        Long qrTicketCount = transactionTemplate.execute(status -> entityManager
                .createQuery("select count(q) from QrTicket q where q.attendee.id in :ids", Long.class)
                .setParameter("ids", expiredIds)
                .getSingleResult());
        assertThat(qrTicketCount).isEqualTo(2);
    }

    private List<Attendee> findAttendees(List<Long> ids) {
        return transactionTemplate.execute(status -> entityManager
                .createQuery("select a from Attendee a where a.id in :ids", Attendee.class)
                .setParameter("ids", ids)
                .getResultList());
    }

    // 한 예약에 두 명을 넣어 (reservation_id, email) 유니크 제약도 함께 확인한다
    private List<Long> persistAttendeesWithQrTicket(LocalDate eventEndDate) {
        Event event = persistEvent("참석자 행사", eventEndDate, eventEndDate);
        EventSchedule schedule = persistSchedule(event, eventEndDate);
        Reservation reservation = persistReservation(
                event, schedule, persistTicket("일반권", 10), persistUser(), eventEndDate);
        return List.of(persistAttendee(reservation, schedule), persistAttendee(reservation, schedule));
    }

    private Long persistAttendee(Reservation reservation, EventSchedule schedule) {
        Attendee attendee = Attendee.builder()
                .reservation(reservation)
                .name("홍길동")
                .phone("010-1234-5678")
                .email(UUID.randomUUID() + "@example.com")
                .birth(LocalDate.of(1990, 1, 1))
                .build();
        entityManager.persist(attendee);
        entityManager.persist(QrTicket.builder()
                .attendee(attendee)
                .eventSchedule(schedule)
                .expiredAt(schedule.getDate().atTime(schedule.getEndTime()))
                .ticketNo(UUID.randomUUID().toString().substring(0, 30))
                .build());
        return attendee.getId();
    }

    private List<EventSessionStatistics> findSessionStats(EventSchedule schedule) {
        return transactionTemplate.execute(status -> entityManager
                .createQuery("select s from EventSessionStatistics s where s.sessionId = :scheduleId",
                        EventSessionStatistics.class)
                .setParameter("scheduleId", schedule.getScheduleId())
                .getResultList());
    }

    private EventSchedule persistSessionStatsSchedule(LocalDate scheduleDate) {
        return persistSchedule(persistEvent("회차 통계 행사", scheduleDate, scheduleDate), scheduleDate);
    }

    private Ticket persistScheduleTicket(EventSchedule schedule, String name, int stock) {
        Ticket ticket = persistTicket(name, stock);
        entityManager.flush();
        entityManager.persist(ScheduleTicket.builder()
                .id(new ScheduleTicketId(ticket.getTicketId(), schedule.getScheduleId()))
                .ticket(ticket)
                .eventSchedule(schedule)
                .remainingStock(stock)
                .saleQuantity(stock)
                .visible(true)
                .build());
        return ticket;
    }

    private void persistCheckedInAttendee(Reservation reservation) {
        entityManager.persist(Attendee.builder()
                .reservation(reservation)
                .name("홍길동")
                .phone("010-1234-5678")
                .email(UUID.randomUUID() + "@example.com")
                .status(true)
                .build());
    }

    private void persistSessionStats(EventSchedule schedule, String ticketType, LocalDate statDate,
                                     int reservations, int cancellations, int stock) {
        entityManager.persist(EventSessionStatistics.builder()
                .eventId(schedule.getEvent().getEventId())
                .sessionId(schedule.getScheduleId())
                .ticketType(ticketType)
                .statDate(statDate)
                .startTime(schedule.getStartTime())
                .endTime(schedule.getEndTime())
                .reservations(reservations)
                .cancellations(cancellations)
                .stock(stock)
                .createdAt(LocalDateTime.now())
                .build());
    }

    private String findStatusCode(Long eventId) {
        return transactionTemplate.execute(status ->
                entityManager.find(Event.class, eventId).getStatusCode().getCode());
    }

    private Event persistEvent(String title, LocalDate startDate, LocalDate endDate) {
        EventStatusCode upcoming = findOrPersistStatusCode("UPCOMING", "진행 예정");
        findOrPersistStatusCode("ONGOING", "진행 중");
        findOrPersistStatusCode("ENDED", "종료");

        Event event = new Event();
        event.setStatusCode(upcoming);
        event.setEventCode("BATCH-" + UUID.randomUUID());
        event.setTitleKr(title);
        event.setTitleEng("Nightly Batch Event");
        event.setHidden(false);

        MainCategory mainCategory = findOrPersist(MainCategory.class, 10, new MainCategory(10, "박람회"));
        SubCategory subCategory = findOrPersist(SubCategory.class, 101, new SubCategory(101, mainCategory, "IT"));

        EventDetail detail = new EventDetail();
        detail.setContent("내용");
        detail.setPolicy("정책");
        detail.setStartDate(startDate);
        detail.setEndDate(endDate);
        detail.setMainCategory(mainCategory);
        detail.setSubCategory(subCategory);
        detail.setRegionCode(findOrPersistRegionCode());
        event.setEventDetail(detail);

        entityManager.persist(event);
        return event;
    }

    private EventStatusCode findOrPersistStatusCode(String code, String name) {
        return entityManager
                .createQuery("select c from EventStatusCode c where c.code = :code", EventStatusCode.class)
                .setParameter("code", code)
                .getResultStream()
                .findFirst()
                .orElseGet(() -> {
                    EventStatusCode statusCode = new EventStatusCode();
                    statusCode.setCode(code);
                    statusCode.setName(name);
                    entityManager.persist(statusCode);
                    return statusCode;
                });
    }

    private RegionCode findOrPersistRegionCode() {
        return entityManager.createQuery("select r from RegionCode r", RegionCode.class)
                .getResultStream()
                .findFirst()
                .orElseGet(() -> {
                    RegionCode regionCode = new RegionCode();
                    regionCode.setCode("SEOUL");
                    regionCode.setName("서울");
                    entityManager.persist(regionCode);
                    return regionCode;
                });
    }

    private <T> T findOrPersist(Class<T> type, Object id, T entity) {
        T found = entityManager.find(type, id);
        if (found != null) {
            return found;
        }
        entityManager.persist(entity);
        return entity;
    }

    private EventSchedule persistSchedule(Event event, LocalDate date) {
        EventSchedule schedule = EventSchedule.builder()
                .event(event)
                .date(date)
                .startTime(LocalTime.of(10, 0))
                .endTime(LocalTime.of(11, 0))
                .weekday(1)
                .build();
        entityManager.persist(schedule);
        return schedule;
    }

    private Users persistUser() {
        Users user = Users.builder()
                .email(UUID.randomUUID() + "@example.com")
                .password("encoded-password")
                .nickname("user")
                .name("테스트 사용자")
                .phone("010-0000-0000")
                .build();
        entityManager.persist(user);
        return user;
    }

    private Ticket persistTicket(String name, int stock) {
        Ticket ticket = Ticket.builder()
                .name(name)
                .price(10000)
                .stock(stock)
                .visible(true)
                .deleted(false)
                .types(TypesEnum.EVENT)
                .build();
        entityManager.persist(ticket);
        return ticket;
    }

    private Reservation persistReservation(Event event, EventSchedule schedule, Ticket ticket, Users user, LocalDate date) {
        ReservationStatusCode confirmed = entityManager.find(ReservationStatusCode.class, 1);
        if (confirmed == null) {
            confirmed = new ReservationStatusCode(1);
            confirmed.setCode("CONFIRMED");
            confirmed.setName("예약 완료");
            entityManager.persist(confirmed);
        }
        Reservation reservation = new Reservation(event, schedule, ticket, user, 1, 10000);
        reservation.setReservationStatusCode(confirmed);
        reservation.setCreatedAt(date.atTime(12, 0));
        entityManager.persist(reservation);
        return reservation;
    }

    private void persistSettlement(Event event) {
        entityManager.persist(Settlement.builder()
                .event(event)
                .eventTitle(event.getTitleKr())
                .totalAmount(BigDecimal.TEN)
                .feeAmount(BigDecimal.ONE)
                .finalAmount(BigDecimal.valueOf(9))
                .build());
    }
}
