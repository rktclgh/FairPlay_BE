package com.fairing.fairplay.event.controller;

import com.fairing.fairplay.common.exception.CustomException;
import com.fairing.fairplay.core.security.CustomUserDetails;
import com.fairing.fairplay.event.dto.EventDetailModificationDto;
import com.fairing.fairplay.event.repository.EventRepository;
import com.fairing.fairplay.event.service.EventAccessGuard;
import com.fairing.fairplay.event.service.EventDetailModificationRequestService;
import com.fairing.fairplay.event.service.EventVersionService;
import com.fairing.fairplay.file.entity.File;
import com.fairing.fairplay.file.repository.FileRepository;
import com.fairing.fairplay.statistics.controller.EventDashboardStatsController;
import com.fairing.fairplay.statistics.controller.HourlyStatisticsController;
import com.fairing.fairplay.statistics.controller.ReservationRateAnalysisController;
import com.fairing.fairplay.statistics.controller.SalesStatisticsController;
import com.fairing.fairplay.statistics.service.hourly.HourlyAnalysisService;
import com.fairing.fairplay.temp.controller.host.EventReservationController;
import com.fairing.fairplay.temp.repository.host.HostEventReservationRepository;
import com.fairing.fairplay.ticket.controller.EventScheduleController;
import com.fairing.fairplay.ticket.controller.ScheduleTicketController;
import com.fairing.fairplay.ticket.controller.TicketController;
import com.fairing.fairplay.ticket.dto.EventScheduleRequestDto;
import com.fairing.fairplay.ticket.dto.TicketRequestDto;
import com.fairing.fairplay.ticket.service.EventScheduleService;
import com.fairing.fairplay.ticket.service.ScheduleTicketService;
import com.fairing.fairplay.ticket.service.TicketService;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** @FunctionAuth가 동작하지 않는 상태에서 행사 소유권을 컨트롤러가 직접 확인하는지 검증한다. */
class EventOwnershipControllerTest {

    private static final Long EVENT_ID = 1L;
    private static final Long MANAGER_ID = 10L;
    private static final LocalDate DAY = LocalDate.of(2026, 12, 1);

    private final EventRepository eventRepository = mock(EventRepository.class);
    private final FileRepository fileRepository = mock(FileRepository.class);
    private final EventAccessGuard guard = new EventAccessGuard(eventRepository, fileRepository);

    private final TicketService ticketService = mock(TicketService.class);
    private final EventScheduleService scheduleService = mock(EventScheduleService.class);
    private final ScheduleTicketService scheduleTicketService = mock(ScheduleTicketService.class);
    private final EventVersionService versionService = mock(EventVersionService.class);
    private final EventDetailModificationRequestService modificationService =
            mock(EventDetailModificationRequestService.class);
    private final HourlyAnalysisService hourlyService = mock(HourlyAnalysisService.class);
    private final HostEventReservationRepository hostRepository = mock(HostEventReservationRepository.class);

    private final Map<String, Function<CustomUserDetails, ThrowingCallable>> endpoints = new LinkedHashMap<>();

    @BeforeEach
    void setUp() {
        when(eventRepository.findManagerUserIdByEventId(EVENT_ID)).thenReturn(Optional.of(MANAGER_ID));

        TicketController tickets = new TicketController(ticketService, guard);
        endpoints.put("createTicket", u -> () -> tickets.createTicket(EVENT_ID, new TicketRequestDto(), u));
        endpoints.put("updateTicket", u -> () -> tickets.updateTicket(EVENT_ID, 2L, new TicketRequestDto(), u));
        endpoints.put("deleteTicket", u -> () -> tickets.deleteTicket(EVENT_ID, 2L, u));

        EventScheduleController schedules = new EventScheduleController(scheduleService, guard);
        endpoints.put("createSchedule", u -> () -> schedules.createSchedule(EVENT_ID, new EventScheduleRequestDto(), u));
        endpoints.put("updateSchedule", u -> () -> schedules.updateSchedule(EVENT_ID, 3L, new EventScheduleRequestDto(), u));
        endpoints.put("deleteSchedule", u -> () -> schedules.deleteSchedule(EVENT_ID, 3L, u));

        ScheduleTicketController stock = new ScheduleTicketController(scheduleTicketService, guard);
        endpoints.put("registerScheduleTicket", u -> () -> stock.registerScheduleTicket(EVENT_ID, 3L, List.of(), u));

        EventVersionController versions = new EventVersionController(versionService, modificationService, guard);
        endpoints.put("getEventVersions", u -> () -> versions.getEventVersions(EVENT_ID, Pageable.unpaged(), u));
        endpoints.put("getEventVersion", u -> () -> versions.getEventVersion(EVENT_ID, 1, u));
        endpoints.put("createVersionRestoreRequest", u -> () -> versions.createVersionRestoreRequest(EVENT_ID, 1, u));
        endpoints.put("compareVersions", u -> () -> versions.compareVersions(EVENT_ID, 1, 2, u));

        EventDetailModificationController modifications =
                new EventDetailModificationController(modificationService, guard);
        endpoints.put("createModificationRequest",
                u -> () -> modifications.createModificationRequest(EVENT_ID, new EventDetailModificationDto(), u));
        endpoints.put("getPendingModificationRequest",
                u -> () -> modifications.getPendingModificationRequest(EVENT_ID, u));

        HourlyStatisticsController hourly = new HourlyStatisticsController(hourlyService, guard);
        endpoints.put("stats/hourly", u -> () -> hourly.getHourlyStatistics(EVENT_ID, DAY, DAY, u));
        endpoints.put("stats/hourly/date", u -> () -> hourly.getHourlyStatisticsByDate(EVENT_ID, DAY, u));
        endpoints.put("stats/day-of-week", u -> () -> hourly.getDayOfWeekSummary(EVENT_ID, DAY, DAY, u));
        endpoints.put("stats/time-period", u -> () -> hourly.getMonthlyTimePeriodSummary(EVENT_ID, DAY, DAY, u));

        ReservationRateAnalysisController rate = new ReservationRateAnalysisController(
                mock(com.fairing.fairplay.statistics.service.reservation.ReservationRateAnalysisService.class), guard);
        endpoints.put("stats/reservationRate", u -> () -> rate.getReservationRateAnalysis(EVENT_ID, DAY, DAY, u));
        endpoints.put("stats/reservationRate/hourly", u -> () -> rate.getHourlyReservationRate(EVENT_ID, DAY, DAY, u));
        endpoints.put("stats/reservationRate/daily", u -> () -> rate.getDailyReservationRate(EVENT_ID, DAY, DAY, u));

        SalesStatisticsController sales = new SalesStatisticsController(
                mock(com.fairing.fairplay.statistics.service.sales.SalesStatisticsService.class), guard);
        endpoints.put("stats/sales", u -> () -> sales.getSalesStatistics(EVENT_ID, DAY, DAY, u));

        EventDashboardStatsController dashboard = new EventDashboardStatsController(
                mock(com.fairing.fairplay.statistics.service.reservation.StatisticsService.class), guard);
        endpoints.put("stats/reservations", u -> () -> dashboard.getEventDashboard(EVENT_ID, DAY, DAY, u));
    }

    @TestFactory
    Stream<DynamicTest> managerOfAnotherEventIsRefusedEverywhere() {
        return endpoints.entrySet().stream().map(e -> DynamicTest.dynamicTest(e.getKey(), () ->
                assertStatus(e.getValue().apply(user(99L, "EVENT_MANAGER")), HttpStatus.FORBIDDEN)));
    }

    @TestFactory
    Stream<DynamicTest> commonUserAndAnonymousAreRefusedEverywhere() {
        return endpoints.entrySet().stream().map(e -> DynamicTest.dynamicTest(e.getKey(), () -> {
            assertStatus(e.getValue().apply(user(5L, "COMMON")), HttpStatus.FORBIDDEN);
            assertStatus(e.getValue().apply(null), HttpStatus.UNAUTHORIZED);
        }));
    }

    @TestFactory
    Stream<DynamicTest> ownerAndAdminAreAllowedEverywhere() {
        return endpoints.entrySet().stream().map(e -> DynamicTest.dynamicTest(e.getKey(), () -> {
            assertThatCode(e.getValue().apply(user(MANAGER_ID, "EVENT_MANAGER"))).doesNotThrowAnyException();
            assertThatCode(e.getValue().apply(user(1L, "ADMIN"))).doesNotThrowAnyException();
        }));
    }

    @Test
    void refusedWritesNeverReachTheServices() {
        endpoints.values().forEach(e -> assertThatThrownBy(e.apply(user(99L, "EVENT_MANAGER"))));

        verifyNoInteractions(ticketService, scheduleService, scheduleTicketService, versionService,
                modificationService, hourlyService);
    }

    @Test
    void modificationRequestCannotDeleteFilesOfAnotherTarget() {
        File own = mock(File.class);
        when(own.getId()).thenReturn(7L);
        when(fileRepository.findByTargetTypeAndTargetId("EVENT", EVENT_ID)).thenReturn(List.of(own));
        EventDetailModificationController controller =
                new EventDetailModificationController(modificationService, guard);

        EventDetailModificationDto foreign = new EventDetailModificationDto();
        foreign.setDeletedFileIds(List.of(7L, 8L));
        assertStatus(() -> controller.createModificationRequest(EVENT_ID, foreign, user(MANAGER_ID, "EVENT_MANAGER")),
                HttpStatus.FORBIDDEN);

        EventDetailModificationDto linked = new EventDetailModificationDto();
        linked.setDeletedFileIds(List.of(7L));
        assertThatCode(() -> controller.createModificationRequest(
                EVENT_ID, linked, user(MANAGER_ID, "EVENT_MANAGER"))).doesNotThrowAnyException();
    }

    @Test
    void hostReservationStatisticsAreOnlyForTheHostOrAdmin() {
        EventReservationController controller = new EventReservationController(hostRepository, guard);

        assertStatus(() -> controller.getHostEventReservationStatistics(MANAGER_ID, user(99L, "EVENT_MANAGER")),
                HttpStatus.FORBIDDEN);
        assertStatus(() -> controller.getDailyTrend(MANAGER_ID, user(99L, "BOOTH_MANAGER")), HttpStatus.FORBIDDEN);
        verifyNoInteractions(hostRepository);

        controller.getHostEventReservationStatistics(MANAGER_ID, user(MANAGER_ID, "EVENT_MANAGER"));
        controller.getDailyTrend(MANAGER_ID, user(1L, "ADMIN"));
        verify(hostRepository).getHostEventReservationStatistics(MANAGER_ID);
        verify(hostRepository).getDailyTrend(MANAGER_ID);
    }

    private static void assertStatus(ThrowingCallable call, HttpStatus status) {
        assertThatThrownBy(call)
                .isInstanceOfSatisfying(CustomException.class,
                        e -> org.assertj.core.api.Assertions.assertThat(e.getStatus()).isEqualTo(status));
    }

    private static CustomUserDetails user(Long userId, String roleCode) {
        return new CustomUserDetails(userId, "user" + userId + "@example.com", roleCode, 0);
    }
}
