package com.fairing.fairplay.booth.service;

import com.fairing.fairplay.booth.dto.BoothApplicationRequestDto;
import com.fairing.fairplay.booth.dto.BoothPaymentPageDto;
import com.fairing.fairplay.booth.dto.BoothPaymentStatusUpdateDto;
import com.fairing.fairplay.booth.entity.Booth;
import com.fairing.fairplay.booth.entity.BoothApplication;
import com.fairing.fairplay.booth.entity.BoothApplicationStatusCode;
import com.fairing.fairplay.booth.entity.BoothPaymentStatusCode;
import com.fairing.fairplay.booth.entity.BoothType;
import com.fairing.fairplay.booth.repository.BoothApplicationRepository;
import com.fairing.fairplay.booth.repository.BoothApplicationStatusCodeRepository;
import com.fairing.fairplay.booth.repository.BoothPaymentStatusCodeRepository;
import com.fairing.fairplay.booth.repository.BoothRepository;
import com.fairing.fairplay.booth.repository.BoothTypeRepository;
import com.fairing.fairplay.common.exception.CustomException;
import com.fairing.fairplay.event.entity.Event;
import com.fairing.fairplay.event.repository.EventRepository;
import com.fairing.fairplay.user.entity.BoothAdmin;
import com.fairing.fairplay.user.entity.Users;
import com.fairing.fairplay.user.repository.UserRepository;
import com.fairing.fairplay.user.entity.UserRoleCode;
import com.fairing.fairplay.user.repository.UserRoleCodeRepository;
import com.fairing.fairplay.core.service.UserSessionRevocationService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class BoothApplicationPaymentTargetTest {

    @Mock
    private BoothRepository boothRepository;
    @Mock
    private BoothTypeRepository boothTypeRepository;
    @Mock
    private BoothApplicationRepository boothApplicationRepository;
    @Mock
    private BoothPaymentStatusCodeRepository paymentCodeRepository;
    @Mock
    private EventRepository eventRepository;
    @Mock
    private BoothApplicationStatusCodeRepository statusCodeRepository;
    @Mock
    private UserRepository userRepository;
    @Mock
    private UserRoleCodeRepository userRoleCodeRepository;
    @Mock
    private UserSessionRevocationService userSessionRevocationService;
    @InjectMocks
    private BoothApplicationService service;

    @Test
    void paymentStatusIsAppliedToTheApplicationWithThatIdNotToABoothWithThatId() {
        BoothApplication application = application(5L, 1L, "APPROVED");
        BoothPaymentStatusCode paid = mock(BoothPaymentStatusCode.class);
        when(boothApplicationRepository.findById(5L)).thenReturn(Optional.of(application));
        when(paymentCodeRepository.findByCode("PAID")).thenReturn(Optional.of(paid));
        application.setBoothEmail("booth@example.com");
        when(userRepository.findByEmail("booth@example.com")).thenReturn(Optional.of(new Users(300L)));
        when(userRoleCodeRepository.findByCode("BOOTH_MANAGER")).thenReturn(Optional.of(mock(UserRoleCode.class)));
        BoothPaymentStatusUpdateDto dto = new BoothPaymentStatusUpdateDto();
        dto.setPaymentStatusCode("PAID");

        service.updatePaymentStatus(5L, dto);

        assertThat(application.getBoothPaymentStatusCode()).isSameAs(paid);
        verifyNoInteractions(boothRepository);
    }

    @Test
    void boothIdResolvesToTheApprovedApplicationOfTheSameEvent() {
        when(boothRepository.findById(77L)).thenReturn(Optional.of(booth(77L, 1L, 300L)));
        List<BoothApplication> applications = List.of(
                application(9L, 2L, "APPROVED"), application(8L, 1L, "REJECTED"), application(7L, 1L, "APPROVED"));
        when(boothApplicationRepository.findByBoothEmailOrderByApplyAtDesc("booth@example.com"))
                .thenReturn(applications);

        assertThat(service.findApprovedApplicationIdByBooth(77L, 300L)).isEqualTo(7L);
    }

    @Test
    void paymentPageMasksTheContactButKeepsPaymentFields() {
        BoothApplication application = application(5L, 1L, "APPROVED");
        application.setBoothTitle("부스");
        application.setManagerName("홍길동");
        application.setContactEmail("hong@example.com");
        BoothType type = new BoothType();
        type.setPrice(1000);
        application.setBoothType(type);
        BoothPaymentStatusCode pending = new BoothPaymentStatusCode();
        ReflectionTestUtils.setField(pending, "code", "PENDING");
        application.setBoothPaymentStatusCode(pending);
        when(boothApplicationRepository.findPaymentPageById(5L)).thenReturn(Optional.of(application));

        BoothPaymentPageDto page = service.getBoothPaymentInfo(5L);

        assertThat(page.getManagerName()).isEqualTo("홍**");
        assertThat(page.getContactEmail()).isEqualTo("h***@example.com");
        assertThat(page.getBoothTitle()).isEqualTo("부스");
        assertThat(page.getPrice()).isEqualTo(1000);
    }

    @Test
    void anotherUsersBoothIsNotResolved() {
        when(boothRepository.findById(77L)).thenReturn(Optional.of(booth(77L, 1L, 300L)));

        assertThatThrownBy(() -> service.findApprovedApplicationIdByBooth(77L, 999L))
                .isInstanceOfSatisfying(CustomException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.FORBIDDEN));
    }

    @Test
    void applyingWithABoothTypeOfAnotherEventIsRefused() {
        BoothType cheapTypeOfEventTwo = new BoothType();
        cheapTypeOfEventTwo.setId(50L);
        BoothApplicationRequestDto dto = new BoothApplicationRequestDto();
        dto.setStartDate(LocalDate.of(2027, 1, 1));
        dto.setEndDate(LocalDate.of(2027, 1, 2));
        dto.setBoothTypeId(50L);
        when(eventRepository.findById(1L)).thenReturn(Optional.of(event(1L)));
        when(statusCodeRepository.findByCode("PENDING")).thenReturn(Optional.of(new BoothApplicationStatusCode()));
        when(paymentCodeRepository.findByCode("PENDING")).thenReturn(Optional.of(new BoothPaymentStatusCode()));
        when(boothTypeRepository.findById(50L)).thenReturn(Optional.of(cheapTypeOfEventTwo));
        when(boothTypeRepository.existsByIdAndEvent_EventId(50L, 1L)).thenReturn(false);

        assertThatThrownBy(() -> service.applyBooth(1L, dto))
                .isInstanceOfSatisfying(CustomException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST));
        verify(boothApplicationRepository, never()).save(any());
    }

    private static Event event(Long eventId) {
        Event event = new Event();
        event.setEventId(eventId);
        return event;
    }

    private static BoothApplication application(Long id, Long eventId, String status) {
        BoothApplicationStatusCode statusCode = new BoothApplicationStatusCode();
        ReflectionTestUtils.setField(statusCode, "code", status);
        BoothApplication application = new BoothApplication();
        application.setId(id);
        application.setEvent(event(eventId));
        application.setBoothApplicationStatusCode(statusCode);
        return application;
    }

    private static Booth booth(Long boothId, Long eventId, Long adminUserId) {
        Users user = new Users(adminUserId);
        user.setEmail("booth@example.com");
        BoothAdmin admin = new BoothAdmin();
        admin.setUserId(adminUserId);
        admin.setUser(user);
        Booth booth = new Booth();
        booth.setId(boothId);
        booth.setEvent(event(eventId));
        booth.setBoothAdmin(admin);
        return booth;
    }
}
