package com.fairing.fairplay.event.controller;

import com.fairing.fairplay.event.service.EventAccessGuard;
import com.fairing.fairplay.core.etc.FunctionAuth;
import com.fairing.fairplay.core.security.CustomUserDetails;
import com.fairing.fairplay.event.dto.EventDetailModificationResponseDto;
import com.fairing.fairplay.event.dto.EventDetailResponseDto;
import com.fairing.fairplay.event.dto.EventVersionComparisonDto;
import com.fairing.fairplay.event.dto.EventVersionResponseDto;
import com.fairing.fairplay.event.service.EventDetailModificationRequestService;
import com.fairing.fairplay.event.service.EventVersionService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/events/{eventId}/versions")
@RequiredArgsConstructor
@Slf4j
public class EventVersionController {

    private final EventVersionService eventVersionService;
    private final EventDetailModificationRequestService modificationRequestService;
    private final EventAccessGuard eventAccessGuard;

    @GetMapping
    @PreAuthorize("hasAuthority('EVENT_MANAGER') or hasAuthority('ADMIN')")
    @FunctionAuth("getEventVersions")
    public ResponseEntity<Page<EventVersionResponseDto>> getEventVersions(
            @PathVariable Long eventId,
            Pageable pageable,
            @AuthenticationPrincipal CustomUserDetails auth) {

        eventAccessGuard.requireAdminOrEventManager(eventId, auth);
        log.info("행사 버전 목록 조회 시도: eventId={}", eventId);
        Page<EventVersionResponseDto> responseDto = eventVersionService.getEventVersionResponses(eventId, pageable);
        log.info("조회 성공");

        return ResponseEntity.ok(responseDto);
    }

    @GetMapping("/{versionNumber}")
    @PreAuthorize("hasAuthority('EVENT_MANAGER') or hasAuthority('ADMIN')")
    @FunctionAuth("getEventVersion")
    public ResponseEntity<EventDetailResponseDto> getEventVersion(
            @PathVariable Long eventId,
            @PathVariable Integer versionNumber,
            @AuthenticationPrincipal CustomUserDetails auth) {

        eventAccessGuard.requireAdminOrEventManager(eventId, auth);
        EventDetailResponseDto responseDto = eventVersionService.getEventVersionAsDetailResponse(eventId, versionNumber);

        return ResponseEntity.ok(responseDto);
    }

    @PostMapping("/{versionNumber}/restore-request")
    @PreAuthorize("hasAuthority('EVENT_MANAGER') or hasAuthority('ADMIN')")
    @FunctionAuth("createVersionRestoreRequest")
    public ResponseEntity<EventDetailModificationResponseDto> createVersionRestoreRequest(
            @PathVariable Long eventId,
            @PathVariable Integer versionNumber,
            @AuthenticationPrincipal CustomUserDetails auth) {

        eventAccessGuard.requireAdminOrEventManager(eventId, auth);
        EventDetailModificationResponseDto responseDto = modificationRequestService.createVersionRestoreRequestResponse(
                eventId, versionNumber, auth.getUserId());

        return ResponseEntity.ok(responseDto);
    }

    @GetMapping("/compare")
    @PreAuthorize("hasAuthority('EVENT_MANAGER') or hasAuthority('ADMIN')")
    @FunctionAuth("compareVersions")
    public ResponseEntity<EventVersionComparisonDto> compareVersions(
            @PathVariable Long eventId,
            @RequestParam Integer version1,
            @RequestParam Integer version2,
            @AuthenticationPrincipal CustomUserDetails auth) {

        eventAccessGuard.requireAdminOrEventManager(eventId, auth);
        EventVersionComparisonDto comparisonDto = eventVersionService.compareVersions(eventId, version1, version2);

        return ResponseEntity.ok(comparisonDto);
    }
}
