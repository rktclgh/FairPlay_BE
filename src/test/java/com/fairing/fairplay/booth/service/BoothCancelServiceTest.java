package com.fairing.fairplay.booth.service;

import com.fairing.fairplay.booth.entity.Booth;
import com.fairing.fairplay.booth.entity.BoothType;
import com.fairing.fairplay.common.exception.CustomException;
import com.fairing.fairplay.payment.entity.Payment;
import com.fairing.fairplay.payment.entity.PaymentStatusCode;
import com.fairing.fairplay.user.entity.BoothAdmin;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.mockito.Spy;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verifyNoInteractions;
import com.fairing.fairplay.admin.repository.AccountLevelRepository;
import com.fairing.fairplay.booth.dto.BoothCancelRequestDto;
import com.fairing.fairplay.booth.entity.BoothApplication;
import com.fairing.fairplay.booth.entity.BoothApplicationStatusCode;
import com.fairing.fairplay.booth.entity.BoothPaymentStatusCode;
import com.fairing.fairplay.booth.repository.BoothApplicationRepository;
import com.fairing.fairplay.booth.repository.BoothApplicationStatusCodeRepository;
import com.fairing.fairplay.booth.repository.BoothPaymentStatusCodeRepository;
import com.fairing.fairplay.booth.repository.BoothRepository;
import com.fairing.fairplay.core.email.service.BoothEmailService;
import com.fairing.fairplay.core.service.UserSessionRevocationService;
import com.fairing.fairplay.event.entity.Event;
import com.fairing.fairplay.file.repository.FileRepository;
import com.fairing.fairplay.file.service.FileService;
import com.fairing.fairplay.notification.service.NotificationService;
import com.fairing.fairplay.payment.repository.PaymentRepository;
import com.fairing.fairplay.payment.service.RefundService;
import com.fairing.fairplay.user.entity.Users;
import com.fairing.fairplay.user.repository.BoothAdminRepository;
import com.fairing.fairplay.user.repository.EventAdminRepository;
import com.fairing.fairplay.user.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class BoothCancelServiceTest {

    @Mock
    private BoothApplicationRepository boothApplicationRepository;
    @Mock
    private BoothApplicationStatusCodeRepository statusCodeRepository;
    @Mock
    private BoothPaymentStatusCodeRepository paymentCodeRepository;
    @Mock
    private BoothRepository boothRepository;
    @Mock
    private UserRepository userRepository;
    @Mock
    private BoothAdminRepository boothAdminRepository;
    @Mock
    private AccountLevelRepository accountLevelRepository;
    @Mock
    private EventAdminRepository eventAdminRepository;
    @Mock
    private FileRepository fileRepository;
    @Mock
    private FileService fileService;
    @Mock
    private BoothEmailService boothEmailService;
    @Mock
    private NotificationService notificationService;
    @Mock
    private PaymentRepository paymentRepository;
    @Mock
    private RefundService refundService;
    @Mock
    private UserSessionRevocationService userSessionRevocationService;

    @Spy
    private BoothCancelTokenService boothCancelTokenService = new BoothCancelTokenService(
            "unit-test-secret", "https://example.com", Duration.ofDays(30), Clock.systemUTC());

    @InjectMocks
    private BoothCancelService boothCancelService;

    @Test
    void requestBoothCancelRevokesDeletedBoothAdminSessions() {
        Event event = new Event();
        event.setEventId(1L);
        event.setTitleKr("행사");

        BoothApplicationStatusCode applicationStatus = org.mockito.Mockito.mock(BoothApplicationStatusCode.class);
        when(applicationStatus.getCode()).thenReturn("APPROVED");

        BoothPaymentStatusCode currentPaymentStatus = org.mockito.Mockito.mock(BoothPaymentStatusCode.class);
        when(currentPaymentStatus.getCode()).thenReturn("PAID");

        BoothPaymentStatusCode cancelledPaymentStatus = org.mockito.Mockito.mock(BoothPaymentStatusCode.class);

        BoothApplication application = new BoothApplication();
        application.setId(7L);
        application.setEvent(event);
        application.setContactEmail("booth@example.com");
        application.setBoothEmail("admin@example.com");
        application.setBoothTitle("A-1");
        application.setBoothApplicationStatusCode(applicationStatus);
        application.setBoothPaymentStatusCode(currentPaymentStatus);

        Users boothAdmin = new Users();
        boothAdmin.setUserId(42L);

        BoothCancelRequestDto request = new BoothCancelRequestDto();
        request.setToken(boothCancelTokenService.createToken(7L));
        request.setCancelReason("cancel");

        when(boothApplicationRepository.findById(7L)).thenReturn(Optional.of(application));
        when(paymentCodeRepository.findByCode("CANCELLED")).thenReturn(Optional.of(cancelledPaymentStatus));
        when(paymentRepository.findByPaymentTargetType_PaymentTargetCodeAndTargetId("BOOTH_APPLICATION", 7L))
                .thenReturn(List.of());
        when(userRepository.findByEmail("admin@example.com")).thenReturn(Optional.of(boothAdmin));
        when(boothRepository.findByEventAndIsDeletedFalse(event)).thenReturn(List.of());
        when(boothAdminRepository.findByUser(boothAdmin)).thenReturn(Optional.empty());
        when(accountLevelRepository.findByUserId(42L)).thenReturn(null);
        when(fileRepository.findByTargetTypeAndTargetId("BOOTH_APPLICATION", 7L)).thenReturn(List.of());
        when(eventAdminRepository.findByEvent(event)).thenReturn(null);

        boothCancelService.requestBoothCancel(7L, request);

        verify(userRepository).save(boothAdmin);
        verify(userSessionRevocationService).revokeAfterCommit(42L);
    }

    @Test
    void cancelIsRefusedWithoutAValidTokenForThatApplication() {
        BoothCancelRequestDto request = new BoothCancelRequestDto();
        request.setCancelReason("attack");

        for (String token : new String[] {null, "", "booth@example.com", boothCancelTokenService.createToken(8L)}) {
            request.setToken(token);
            assertForbidden(() -> boothCancelService.requestBoothCancel(7L, request));
            assertForbidden(() -> boothCancelService.getBoothCancelInfo(7L, token));
        }

        verifyNoInteractions(boothApplicationRepository, boothRepository, userRepository, refundService);
    }

    @Test
    void cancelInfoMasksTheContactEmail() {
        BoothApplication application = approvedApplication("PENDING");
        application.setBoothType(new BoothType());
        when(boothApplicationRepository.findById(7L)).thenReturn(Optional.of(application));

        assertThat(boothCancelService.getBoothCancelInfo(7L, boothCancelTokenService.createToken(7L)).getContactEmail())
                .isEqualTo("b***@example.com");
    }

    @Test
    void cancelDeletesOnlyOwnBoothAndRequestsRefundOfTheRemainingCompletedAmount() {
        BoothApplication application = approvedApplication("PAID");
        Booth own = booth(1L, "admin@example.com");
        Booth sameTitleOfAnother = booth(2L, "other@example.com");
        Users payer = new Users(42L);
        Payment completed = payment(100L, "COMPLETED", payer);
        completed.setRefundedAmount(BigDecimal.valueOf(300));
        Payment pending = payment(101L, "PENDING", payer);
        BoothPaymentStatusCode cancelled = new BoothPaymentStatusCode();

        when(boothApplicationRepository.findById(7L)).thenReturn(Optional.of(application));
        when(paymentCodeRepository.findByCode("CANCELLED")).thenReturn(Optional.of(cancelled));
        when(paymentRepository.findByPaymentTargetType_PaymentTargetCodeAndTargetId("BOOTH_APPLICATION", 7L))
                .thenReturn(List.of(completed, pending));
        when(userRepository.findByEmail("admin@example.com")).thenReturn(Optional.of(payer));
        when(boothRepository.findByEventAndIsDeletedFalse(application.getEvent()))
                .thenReturn(List.of(own, sameTitleOfAnother));

        BoothCancelRequestDto request = new BoothCancelRequestDto();
        request.setToken(boothCancelTokenService.createToken(7L));
        boothCancelService.requestBoothCancel(7L, request);

        assertThat(own.getIsDeleted()).isTrue();
        assertThat(sameTitleOfAnother.getBoothAdmin()).isNotNull();
        verify(boothRepository, never()).save(sameTitleOfAnother);
        verify(fileRepository).findByTargetTypeAndTargetId("BOOTH", 1L);
        verify(fileRepository, never()).findByTargetTypeAndTargetId("BOOTH", 2L);
        verify(refundService).requestRefund(eq(100L),
                argThat(refund -> refund.getRefundRequestAmount().compareTo(BigDecimal.valueOf(700)) == 0), eq(42L));
        verify(refundService, never()).requestRefund(eq(101L), any(), any());
    }

    private static void assertForbidden(ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(CustomException.class,
                e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.FORBIDDEN));
    }

    private static BoothApplication approvedApplication(String paymentStatus) {
        Event event = new Event();
        event.setEventId(1L);
        event.setTitleKr("행사");
        BoothApplicationStatusCode approved = new BoothApplicationStatusCode();
        ReflectionTestUtils.setField(approved, "code", "APPROVED");
        BoothPaymentStatusCode payment = new BoothPaymentStatusCode();
        ReflectionTestUtils.setField(payment, "code", paymentStatus);
        BoothApplication application = new BoothApplication();
        application.setId(7L);
        application.setEvent(event);
        application.setContactEmail("booth@example.com");
        application.setBoothEmail("admin@example.com");
        application.setBoothTitle("A-1");
        application.setBoothApplicationStatusCode(approved);
        application.setBoothPaymentStatusCode(payment);
        return application;
    }

    private static Booth booth(Long id, String adminEmail) {
        Users user = new Users(id);
        user.setEmail(adminEmail);
        BoothAdmin admin = new BoothAdmin();
        admin.setUser(user);
        Booth booth = new Booth();
        booth.setId(id);
        booth.setBoothTitle("A-1");
        booth.setBoothAdmin(admin);
        return booth;
    }

    private static Payment payment(Long id, String status, Users user) {
        return Payment.builder()
                .paymentId(id)
                .user(user)
                .amount(BigDecimal.valueOf(1000))
                .paymentStatusCode(PaymentStatusCode.builder().code(status).build())
                .build();
    }
}
