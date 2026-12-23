package com.fairing.fairplay.ticket.controller;

import com.fairing.fairplay.core.security.CustomUserDetails;
import com.fairing.fairplay.event.service.EventAccessGuard;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import com.fairing.fairplay.core.etc.FunctionAuth;
import com.fairing.fairplay.ticket.dto.ScheduleTicketRequestDto;
import com.fairing.fairplay.ticket.dto.ScheduleTicketResponseDto;
import com.fairing.fairplay.ticket.service.ScheduleTicketService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/events/{eventId}/schedule/{scheduleId}/tickets")
@RequiredArgsConstructor
public class ScheduleTicketController {

    private final ScheduleTicketService scheduleTicketService;
    private final EventAccessGuard eventAccessGuard;

    // 회차별 티켓 설정 등록
    @PostMapping
    @FunctionAuth("registerScheduleTicket")
    public ResponseEntity<Void> registerScheduleTicket(
            @PathVariable Long eventId,
            @PathVariable Long scheduleId,
            @RequestBody List<ScheduleTicketRequestDto> ticketList,
            @AuthenticationPrincipal CustomUserDetails userDetails) {

        eventAccessGuard.requireAdminOrEventManager(eventId, userDetails);
        scheduleTicketService.registerScheduleTicket(eventId, scheduleId, ticketList);

        return ResponseEntity.ok().build();
    }

    // 회차별 티켓 설정 조회 (일반 사용자도 예매를 위해 접근 가능)
    @GetMapping
    public ResponseEntity<List<ScheduleTicketResponseDto>> getScheduleTickets(
            @PathVariable Long eventId,
            @PathVariable Long scheduleId) {
        return ResponseEntity.ok(scheduleTicketService.getScheduleTickets(eventId, scheduleId));
    }
}
