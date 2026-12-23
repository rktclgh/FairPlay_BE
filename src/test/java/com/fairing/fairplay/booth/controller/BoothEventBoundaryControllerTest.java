package com.fairing.fairplay.booth.controller;

import com.fairing.fairplay.booth.dto.BoothApplicationStatusUpdateDto;
import com.fairing.fairplay.booth.dto.BoothPaymentStatusUpdateDto;
import com.fairing.fairplay.booth.dto.BoothTypeDto;
import com.fairing.fairplay.booth.dto.BoothUpdateRequestDto;
import com.fairing.fairplay.booth.repository.BoothApplicationRepository;
import com.fairing.fairplay.booth.repository.BoothRepository;
import com.fairing.fairplay.booth.repository.BoothTypeRepository;
import com.fairing.fairplay.booth.service.BoothApplicationService;
import com.fairing.fairplay.booth.service.BoothService;
import com.fairing.fairplay.common.exception.CustomException;
import com.fairing.fairplay.core.security.CustomUserDetails;
import com.fairing.fairplay.event.repository.EventRepository;
import com.fairing.fairplay.event.service.EventAccessGuard;
import com.fairing.fairplay.file.repository.FileRepository;
import com.fairing.fairplay.user.dto.BoothAdminRequestDto;
import com.fairing.fairplay.user.repository.UserRepository;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 행사 1의 담당자가 경로에 행사 1을 넣고 다른 행사의 부스/신청 ID를 넘기는 공격을 막는지 검증한다. */
class BoothEventBoundaryControllerTest {

    private static final Long MY_EVENT = 1L;
    private static final Long MINE = 100L;
    private static final Long FOREIGN = 200L;

    private final BoothService boothService = mock(BoothService.class);
    private final BoothApplicationService applicationService = mock(BoothApplicationService.class);
    private final EventRepository eventRepository = mock(EventRepository.class);
    private final BoothRepository boothRepository = mock(BoothRepository.class);
    private final BoothTypeRepository boothTypeRepository = mock(BoothTypeRepository.class);
    private final BoothApplicationRepository applicationRepository = mock(BoothApplicationRepository.class);
    private final FileRepository fileRepository = mock(FileRepository.class);

    private final BoothController boothController = new BoothController(
            boothService, eventRepository, boothRepository, mock(UserRepository.class), boothTypeRepository,
            new EventAccessGuard(eventRepository, fileRepository));
    private final BoothApplicationController applicationController =
            new BoothApplicationController(applicationService, eventRepository, applicationRepository);

    private final CustomUserDetails manager = new CustomUserDetails(10L, "manager@example.com", "EVENT_MANAGER", 2);

    @BeforeEach
    void setUp() {
        when(eventRepository.findManagerUserIdByEventId(MY_EVENT)).thenReturn(Optional.of(10L));
        when(boothRepository.existsByIdAndEvent_EventId(MINE, MY_EVENT)).thenReturn(true);
        when(boothTypeRepository.existsByIdAndEvent_EventId(MINE, MY_EVENT)).thenReturn(true);
        when(applicationRepository.existsByIdAndEvent_EventId(MINE, MY_EVENT)).thenReturn(true);
    }

    @Test
    void boothsAndBoothTypesOfAnotherEventAreNotReachable() {
        assertStatus(() -> boothController.updateBooth(MY_EVENT, FOREIGN, new BoothUpdateRequestDto(), manager), HttpStatus.NOT_FOUND);
        assertStatus(() -> boothController.deleteBooth(MY_EVENT, FOREIGN, manager), HttpStatus.NOT_FOUND);
        assertStatus(() -> boothController.updateBoothAdminInfo(MY_EVENT, FOREIGN, manager, new BoothAdminRequestDto()), HttpStatus.NOT_FOUND);
        assertStatus(() -> boothController.updateBoothType(MY_EVENT, FOREIGN, mock(BoothTypeDto.class), manager), HttpStatus.NOT_FOUND);
        assertStatus(() -> boothController.deleteBoothType(MY_EVENT, FOREIGN, manager), HttpStatus.NOT_FOUND);
        verifyNoInteractions(boothService);
    }

    @Test
    void ownBoothsAndBoothTypesStillWork() {
        boothController.updateBooth(MY_EVENT, MINE, new BoothUpdateRequestDto(), manager);
        boothController.deleteBooth(MY_EVENT, MINE, manager);
        boothController.updateBoothType(MY_EVENT, MINE, mock(BoothTypeDto.class), manager);
        boothController.deleteBoothType(MY_EVENT, MINE, manager);

        verify(boothService).updateBooth(eq(MINE), any());
        verify(boothService).deleteBooth(MINE);
        verify(boothService).updateBoothType(eq(MINE), any());
        verify(boothService).deleteBoothType(MINE);
    }

    @Test
    void boothUpdateCannotDeleteFilesOfAnotherTarget() {
        BoothUpdateRequestDto dto = mock(BoothUpdateRequestDto.class);
        when(dto.getDeletedFileIds()).thenReturn(List.of(77L));
        when(fileRepository.findByTargetTypeAndTargetId("BOOTH", MINE)).thenReturn(List.of());

        assertStatus(() -> boothController.updateBooth(MY_EVENT, MINE, dto, manager), HttpStatus.FORBIDDEN);
        verifyNoInteractions(boothService);
    }

    @Test
    void applicationsOfAnotherEventAreNotReachable() {
        assertStatus(() -> applicationController.getDetail(manager, MY_EVENT, FOREIGN), HttpStatus.NOT_FOUND);
        assertStatus(() -> applicationController.updateStatus(manager, MY_EVENT, FOREIGN, new BoothApplicationStatusUpdateDto()), HttpStatus.NOT_FOUND);
        assertStatus(() -> applicationController.updatePaymentStatus(manager, MY_EVENT, FOREIGN, new BoothPaymentStatusUpdateDto()), HttpStatus.NOT_FOUND);
        assertStatus(() -> applicationController.cancelApplication(manager, MY_EVENT, FOREIGN), HttpStatus.NOT_FOUND);
        verifyNoInteractions(applicationService);
    }

    @Test
    void anonymousCallerGetsUnauthorizedOnPermitAllPaths() {
        assertStatus(() -> applicationController.getDetail(null, MY_EVENT, MINE), HttpStatus.UNAUTHORIZED);
        assertStatus(() -> applicationController.updatePaymentStatus(null, MY_EVENT, MINE, new BoothPaymentStatusUpdateDto()), HttpStatus.UNAUTHORIZED);
        assertStatus(() -> applicationController.cancelApplication(null, MY_EVENT, MINE), HttpStatus.UNAUTHORIZED);
        verifyNoInteractions(applicationService);
    }

    @Test
    void ownApplicationsStillWork() {
        applicationController.getDetail(manager, MY_EVENT, MINE);
        applicationController.updateStatus(manager, MY_EVENT, MINE, new BoothApplicationStatusUpdateDto());
        applicationController.updatePaymentStatus(manager, MY_EVENT, MINE, new BoothPaymentStatusUpdateDto());

        verify(applicationService).getBoothApplication(MINE);
        verify(applicationService).updateStatus(eq(MINE), any());
        verify(applicationService).updatePaymentStatus(anyLong(), any());
    }

    private static void assertStatus(ThrowingCallable call, HttpStatus status) {
        assertThatThrownBy(call).isInstanceOfSatisfying(CustomException.class,
                e -> assertThat(e.getStatus()).isEqualTo(status));
    }
}
