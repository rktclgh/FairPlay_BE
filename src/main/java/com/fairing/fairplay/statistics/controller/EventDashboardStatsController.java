package com.fairing.fairplay.statistics.controller;

import com.fairing.fairplay.core.security.CustomUserDetails;
import com.fairing.fairplay.event.service.EventAccessGuard;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import com.fairing.fairplay.core.etc.FunctionAuth;
import com.fairing.fairplay.statistics.dto.reservation.EventDashboardStatsDto;
import com.fairing.fairplay.statistics.service.reservation.StatisticsService;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;

@RestController
@RequestMapping("/api/stats")
@RequiredArgsConstructor
public class EventDashboardStatsController {

    private final StatisticsService statisticsService;
    private final EventAccessGuard eventAccessGuard;

    @GetMapping("/reservations/{eventId}")
    @FunctionAuth("getEventDashboard")
    public EventDashboardStatsDto getEventDashboard(
            @PathVariable Long eventId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate start,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate end,
            @AuthenticationPrincipal CustomUserDetails userDetails) {
        eventAccessGuard.requireAdminOrEventManager(eventId, userDetails);
        return statisticsService.getDashboardStats(eventId, start, end);
    }
}