package com.fairing.fairplay.temp.controller.host;

import com.fairing.fairplay.core.security.CustomUserDetails;
import com.fairing.fairplay.event.service.EventAccessGuard;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.fairing.fairplay.temp.dto.host.DailyTrendDto;
import com.fairing.fairplay.temp.dto.host.HostEventReservationDto;
import com.fairing.fairplay.temp.repository.host.HostEventReservationRepository;

import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/host/reservation")
@RequiredArgsConstructor
public class EventReservationController {

    private final HostEventReservationRepository hostEventReservationRepository;
    private final EventAccessGuard eventAccessGuard;

    @GetMapping("/get-event-reservation-statistics/{userId}")
    public HostEventReservationDto getHostEventReservationStatistics(
            @PathVariable Long userId,
            @AuthenticationPrincipal CustomUserDetails userDetails) {
        eventAccessGuard.requireAdminOrSelf(userId, userDetails);
        return hostEventReservationRepository.getHostEventReservationStatistics(userId);
    }

    @GetMapping("/get-daily-trend/{userId}")
    public List<DailyTrendDto> getDailyTrend(
            @PathVariable Long userId,
            @AuthenticationPrincipal CustomUserDetails userDetails) {
        eventAccessGuard.requireAdminOrSelf(userId, userDetails);
        return hostEventReservationRepository.getDailyTrend(userId);
    }

}
