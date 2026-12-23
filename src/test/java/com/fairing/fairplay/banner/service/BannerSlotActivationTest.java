package com.fairing.fairplay.banner.service;

import com.fairing.fairplay.banner.entity.BannerApplication;
import com.fairing.fairplay.banner.repository.BannerApplicationRepository;
import com.fairing.fairplay.event.entity.ApplyStatusCode;
import com.fairing.fairplay.payment.entity.Payment;
import com.fairing.fairplay.payment.entity.PaymentStatusCode;
import com.fairing.fairplay.payment.repository.PaymentRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class BannerSlotActivationTest {

    @Mock
    private JdbcTemplate jdbc;
    @Mock
    private BannerApplicationRepository bannerApplicationRepository;
    @Mock
    private PaymentRepository paymentRepository;
    @InjectMocks
    private BannerApplicationService service;

    @Test
    void unapprovedApplicationIsNotActivated() {
        stub("PENDING", "COMPLETED", 100);

        assertThatThrownBy(() -> service.activateBannerSlots(1L))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("승인");
        verifyNoInteractions(jdbc);
    }

    @Test
    void unpaidOrUnderpaidApplicationIsNotActivated() {
        stub("APPROVED", "PENDING", 100);
        assertThatThrownBy(() -> service.activateBannerSlots(1L))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("결제");

        stub("APPROVED", "COMPLETED", 1);
        assertThatThrownBy(() -> service.activateBannerSlots(1L))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("결제");
        verifyNoInteractions(jdbc);
    }

    @Test
    void approvedAndFullyPaidApplicationProceedsToActivation() {
        stub("APPROVED", "COMPLETED", 100);
        when(jdbc.queryForMap(anyString(), eq(1L))).thenReturn(Map.of("title", "banner"));

        service.activateBannerSlots(1L);

        verify(jdbc).queryForMap(anyString(), eq(1L));
    }

    private void stub(String applicationStatus, String paymentStatus, int paidAmount) {
        ApplyStatusCode statusCode = new ApplyStatusCode();
        ReflectionTestUtils.setField(statusCode, "code", applicationStatus);
        BannerApplication application = BannerApplication.builder()
                .id(1L)
                .statusCode(statusCode)
                .totalAmount(100)
                .build();
        when(bannerApplicationRepository.findById(1L)).thenReturn(Optional.of(application));
        Payment payment = Payment.builder()
                .paymentStatusCode(PaymentStatusCode.builder().code(paymentStatus).build())
                .amount(BigDecimal.valueOf(paidAmount))
                .build();
        lenient().when(paymentRepository.findByPaymentTargetType_PaymentTargetCodeAndTargetId("BANNER_APPLICATION", 1L))
                .thenReturn(List.of(payment));
    }
}
