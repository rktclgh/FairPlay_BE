package com.fairing.fairplay.banner.controller;

import com.fairing.fairplay.banner.dto.BannerPaymentPageDto;
import com.fairing.fairplay.banner.entity.BannerApplication;
import com.fairing.fairplay.banner.repository.BannerApplicationRepository;
import com.fairing.fairplay.banner.service.BannerApplicationService;
import com.fairing.fairplay.notification.service.NotificationService;
import com.fairing.fairplay.payment.repository.PaymentStatusCodeRepository;
import com.fairing.fairplay.payment.service.PaymentService;
import com.fairing.fairplay.user.entity.Users;
import com.fairing.fairplay.user.repository.UserRepository;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class BannerPaymentControllerTest {

    @Test
    void anonymousPaymentPageMasksApplicantButKeepsPaymentFields() {
        BannerApplicationRepository applications = mock(BannerApplicationRepository.class);
        UserRepository users = mock(UserRepository.class);
        BannerApplication application = mock(BannerApplication.class, RETURNS_DEEP_STUBS);
        when(application.getId()).thenReturn(3L);
        when(application.getTitle()).thenReturn("배너");
        when(application.getTotalAmount()).thenReturn(1000);
        when(application.getStatusCode().getCode()).thenReturn("APPROVED");
        when(application.getApplicantId().getUserId()).thenReturn(7L);
        when(application.getPaymentStatus()).thenReturn(null);
        when(applications.findByIdWithDetails(3L)).thenReturn(Optional.of(application));
        when(users.findById(7L)).thenReturn(Optional.of(
                Users.builder().userId(7L).name("홍길동").email("hong@example.com").build()));

        BannerPaymentPageDto page = new BannerPaymentController(
                mock(PaymentService.class), applications, mock(PaymentStatusCodeRepository.class), users,
                mock(NotificationService.class), mock(BannerApplicationService.class))
                .getBannerPaymentPage(3L).getBody();

        assertThat(page.getApplicantName()).isEqualTo("홍**");
        assertThat(page.getApplicantEmail()).isEqualTo("h***@example.com");
        assertThat(page.getTotalAmount()).isEqualTo(1000);
        assertThat(page.getApplicationId()).isEqualTo(3L);
    }
}
