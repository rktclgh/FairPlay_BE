package com.fairing.fairplay.statistics.controller;

import com.fairing.fairplay.core.security.CustomUserDetails;
import com.fairing.fairplay.event.service.EventAccessGuard;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import java.time.LocalDate;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.fairing.fairplay.core.etc.FunctionAuth;
import com.fairing.fairplay.statistics.dto.sales.SalesDashboardResponse;
import com.fairing.fairplay.statistics.service.sales.SalesStatisticsService;

import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/stats")
@RequiredArgsConstructor
public class SalesStatisticsController {

    private final SalesStatisticsService salesService;
    private final EventAccessGuard eventAccessGuard;

    @GetMapping("/sales/{eventId}")
    @FunctionAuth("getSalesStatistics")
    public SalesDashboardResponse getSalesStatistics(
            @PathVariable Long eventId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate start,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate end,
            @AuthenticationPrincipal CustomUserDetails userDetails) {
        eventAccessGuard.requireAdminOrEventManager(eventId, userDetails);
        if (start.isAfter(end)) {
            throw new IllegalArgumentException("시작 날짜는 종료 날짜보다 늦을 수 없습니다.");
        }
        return salesService.getSalesDashboard(eventId, start, end);
    }
}
