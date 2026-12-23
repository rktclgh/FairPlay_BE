package com.fairing.fairplay.qr.service;

import com.fairing.fairplay.attendee.entity.Attendee;
import com.fairing.fairplay.attendee.entity.AttendeeTypeCode;
import com.fairing.fairplay.booth.dto.BoothEntryRequestDto;
import com.fairing.fairplay.booth.entity.Booth;
import com.fairing.fairplay.booth.repository.BoothRepository;
import com.fairing.fairplay.common.exception.CustomException;
import com.fairing.fairplay.core.security.CustomUserDetails;
import com.fairing.fairplay.event.entity.Event;
import com.fairing.fairplay.payment.entity.Payment;
import com.fairing.fairplay.payment.entity.PaymentStatusCode;
import com.fairing.fairplay.payment.repository.PaymentRepository;
import com.fairing.fairplay.qr.dto.scan.ManualCheckRequestDto;
import com.fairing.fairplay.qr.dto.scan.QrCheckRequestDto;
import com.fairing.fairplay.qr.dto.scan.QrCodeDecodeDto;
import com.fairing.fairplay.qr.entity.QrActionCode;
import com.fairing.fairplay.qr.entity.QrCheckStatusCode;
import com.fairing.fairplay.qr.entity.QrTicket;
import com.fairing.fairplay.qr.repository.QrActionCodeRepository;
import com.fairing.fairplay.qr.repository.QrTicketRepository;
import com.fairing.fairplay.qr.util.CodeValidator;
import com.fairing.fairplay.realtime.service.RealtimeSseService;
import com.fairing.fairplay.reservation.entity.Reservation;
import com.fairing.fairplay.reservation.entity.ReservationStatusCode;
import com.fairing.fairplay.reservation.entity.ReservationStatusCodeEnum;
import com.fairing.fairplay.ticket.entity.EventSchedule;
import com.fairing.fairplay.user.entity.EventAdmin;
import com.fairing.fairplay.user.entity.Users;
import com.fairing.fairplay.user.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class QrTicketCheckInTest {

    private static final String CURRENT_CODE = "current-code";
    private static final String REPLACED_CODE = "replaced-code";
    private static final String MANUAL_CODE = "ABCD-EFGH";

    private final QrTicketRepository qrTicketRepository = mock(QrTicketRepository.class);
    private final CodeValidator codeValidator = mock(CodeValidator.class);
    private final UserRepository userRepository = mock(UserRepository.class);
    private final BoothRepository boothRepository = mock(BoothRepository.class);
    private final PaymentRepository paymentRepository = mock(PaymentRepository.class);
    private final QrLogService qrLogService = mock(QrLogService.class);
    private final QrTicketAttendeeService attendeeService = mock(QrTicketAttendeeService.class);
    private final QrEntryValidateService validateService = mock(QrEntryValidateService.class);
    private final QrActionCodeRepository actionCodeRepository = mock(QrActionCodeRepository.class);
    private final RealtimeSseService sseService = mock(RealtimeSseService.class);

    private final QrTicketVerificationService verificationService = new QrTicketVerificationService(
            qrTicketRepository, codeValidator, userRepository, boothRepository, paymentRepository);
    private final QrTicketEntryService entryService = new QrTicketEntryService(
            qrTicketRepository, verificationService, qrLogService, attendeeService, validateService,
            sseService, codeValidator, actionCodeRepository);
    private final QrTicketExitService exitService = new QrTicketExitService(
            qrTicketRepository, verificationService, qrLogService, attendeeService, validateService,
            codeValidator, sseService);

    private final Reservation reservation = mock(Reservation.class);
    private final Event event = mock(Event.class);
    private QrTicket ticket;

    private final CustomUserDetails eventManager = staff(100L, "EVENT_MANAGER");

    @BeforeEach
    void setUp() {
        EventAdmin manager = new EventAdmin();
        manager.setUserId(100L);
        when(event.getEventId()).thenReturn(10L);
        when(event.getManager()).thenReturn(manager);
        EventSchedule schedule = mock(EventSchedule.class);
        when(schedule.getEvent()).thenReturn(event);

        when(reservation.getReservationId()).thenReturn(50L);
        when(reservation.getUser()).thenReturn(Users.builder().userId(7L).build());
        when(reservation.getEvent()).thenReturn(event);
        reservationStatus(ReservationStatusCodeEnum.CONFIRMED);

        AttendeeTypeCode primary = mock(AttendeeTypeCode.class);
        when(attendeeService.findPrimaryTypeCode()).thenReturn(primary);
        when(userRepository.existsById(7L)).thenReturn(true);

        ticket = QrTicket.builder().id(1L).eventSchedule(schedule).expiredAt(LocalDateTime.now().plusHours(1))
                .active(true).qrCode(CURRENT_CODE).manualCode(MANUAL_CODE)
                .attendee(Attendee.builder().id(2L).reservation(reservation).attendeeTypeCode(primary).build())
                .build();
        when(codeValidator.decodeToQrTicket(anyString()))
                .thenReturn(QrCodeDecodeDto.builder().qrTicketId(1L).attendeeId(2L).build());
        when(qrTicketRepository.findById(1L)).thenReturn(Optional.of(ticket));
        when(qrTicketRepository.findByManualCode(MANUAL_CODE)).thenReturn(Optional.of(ticket));
        when(qrTicketRepository.findByQrCode(CURRENT_CODE)).thenReturn(Optional.of(ticket));

        when(qrLogService.determineEntryOrReEntry(ticket)).thenReturn(QrCheckStatusCode.ENTRY);
        when(validateService.validateQrActionCode(anyString())).thenReturn(mock(QrActionCode.class));
        QrCheckStatusCode statusCode = mock(QrCheckStatusCode.class);
        when(statusCode.getCode()).thenReturn(QrCheckStatusCode.ENTRY);
        when(validateService.validateQrCheckStatusCode(anyString())).thenReturn(statusCode);
        when(actionCodeRepository.findByCode(anyString())).thenReturn(Optional.of(mock(QrActionCode.class)));
    }

    @Test
    void currentCodeOfActiveReservationChecksIn() {
        assertThat(entryService.checkInWithQr(qr(CURRENT_CODE), eventManager).getMessage()).contains("체크인 완료");
        assertThat(ticket.getAttendee().getStatus()).isTrue();
        verify(qrLogService).entryQrLog(any(), any(), any());
    }

    @Test
    void replacedCodeIsRefusedBeforeAnythingIsLogged() {
        assertRefused(HttpStatus.UNAUTHORIZED, () -> entryService.checkInWithQr(qr(REPLACED_CODE), eventManager));
        assertRefused(HttpStatus.UNAUTHORIZED, () -> exitService.checkOutWithQr(qr(REPLACED_CODE), eventManager));
        verifyNoInteractions(qrLogService);
    }

    @Test
    void codeOfResetTicketIsRefused() {
        ticket.setQrCode(null);

        assertRefused(HttpStatus.UNAUTHORIZED, () -> entryService.checkInWithQr(qr(REPLACED_CODE), eventManager));
    }

    @Test
    void cancelledOrRefundedReservationIsRefusedOnEveryEntryPath() {
        for (ReservationStatusCodeEnum status : List.of(
                ReservationStatusCodeEnum.CANCELLED, ReservationStatusCodeEnum.REFUNDED)) {
            reservationStatus(status);
            assertEntryRefused();
        }

        reservationStatus(ReservationStatusCodeEnum.CONFIRMED);
        when(reservation.isCanceled()).thenReturn(true);
        assertEntryRefused();
        verify(qrLogService, never()).entryQrLog(any(), any(), any());
    }

    @Test
    void fullyRefundedPaymentIsRefusedButPartialRefundIsNot() {
        payments("REFUNDED");
        assertEntryRefused();

        payments("PARTIAL_REFUNDED");
        assertThat(entryService.checkInWithManual(manual(), eventManager).getMessage()).contains("체크인 완료");
        payments("REFUNDED", "COMPLETED");
        assertThat(entryService.checkInWithQr(qr(CURRENT_CODE), eventManager).getMessage()).contains("체크인 완료");
    }

    @Test
    void staffOfAnotherEventIsRefused() {
        Booth foreignBooth = booth(11L);
        when(boothRepository.findByBoothAdmin_UserId(200L)).thenReturn(List.of(foreignBooth));

        for (CustomUserDetails staff : List.of(staff(101L, "EVENT_MANAGER"), staff(200L, "BOOTH_MANAGER"),
                staff(7L, "COMMON"))) {
            assertRefused(HttpStatus.FORBIDDEN, () -> entryService.checkInWithQr(qr(CURRENT_CODE), staff));
            assertRefused(HttpStatus.FORBIDDEN, () -> entryService.checkInWithManual(manual(), staff));
            assertRefused(HttpStatus.FORBIDDEN, () -> exitService.checkOutWithQr(qr(CURRENT_CODE), staff));
            assertRefused(HttpStatus.FORBIDDEN, () -> exitService.checkOutWithManual(manual(), staff));
        }
        verifyNoInteractions(qrLogService);
    }

    @Test
    void adminAndBoothManagerOfSameEventCanCheckIn() {
        Booth ownBooth = booth(10L);
        when(boothRepository.findByBoothAdmin_UserId(200L)).thenReturn(List.of(ownBooth));

        entryService.checkInWithQr(qr(CURRENT_CODE), staff(1L, "ADMIN"));
        entryService.checkInWithQr(qr(CURRENT_CODE), staff(200L, "BOOTH_MANAGER"));
    }

    private void assertEntryRefused() {
        assertRefused(HttpStatus.FORBIDDEN, () -> entryService.checkInWithQr(qr(CURRENT_CODE), eventManager));
        assertRefused(HttpStatus.FORBIDDEN, () -> entryService.checkInWithManual(manual(), eventManager));
        BoothEntryRequestDto boothEntry = mock(BoothEntryRequestDto.class);
        when(boothEntry.getQrCode()).thenReturn(CURRENT_CODE);
        when(boothEntry.getEventId()).thenReturn(10L);
        assertRefused(HttpStatus.FORBIDDEN, () -> entryService.validateQrTicket(boothEntry));
    }

    private void assertRefused(HttpStatus status, org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(CustomException.class,
                e -> assertThat(e.getStatus()).isEqualTo(status));
    }

    private void reservationStatus(ReservationStatusCodeEnum status) {
        ReservationStatusCode code = new ReservationStatusCode(status.getId());
        when(reservation.getReservationStatusCode()).thenReturn(code);
    }

    private void payments(String... codes) {
        List<Payment> payments = Arrays.stream(codes)
                .map(code -> Payment.builder()
                        .paymentStatusCode(PaymentStatusCode.builder().code(code).build()).build())
                .toList();
        when(paymentRepository.findByPaymentTargetType_PaymentTargetCodeAndTargetId("RESERVATION", 50L))
                .thenReturn(payments);
    }

    private Booth booth(Long eventId) {
        Event boothEvent = mock(Event.class);
        when(boothEvent.getEventId()).thenReturn(eventId);
        Booth booth = new Booth();
        booth.setEvent(boothEvent);
        return booth;
    }

    private static CustomUserDetails staff(Long userId, String role) {
        return new CustomUserDetails(userId, userId + "@example.test", role, 2);
    }

    private static QrCheckRequestDto qr(String code) {
        return QrCheckRequestDto.builder().qrCode(code).build();
    }

    private static ManualCheckRequestDto manual() {
        return ManualCheckRequestDto.builder().manualCode(MANUAL_CODE).build();
    }
}
