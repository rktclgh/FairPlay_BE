package com.fairing.fairplay.qr.service;

import com.fairing.fairplay.attendee.entity.Attendee;
import com.fairing.fairplay.booth.repository.BoothRepository;
import com.fairing.fairplay.common.exception.CustomException;
import com.fairing.fairplay.core.security.CustomUserDetails;
import com.fairing.fairplay.event.entity.Event;
import com.fairing.fairplay.payment.entity.Payment;
import com.fairing.fairplay.payment.repository.PaymentRepository;
import com.fairing.fairplay.reservation.entity.Reservation;
import com.fairing.fairplay.reservation.entity.ReservationStatusCodeEnum;
import com.fairing.fairplay.qr.entity.QrTicket;
import com.fairing.fairplay.qr.repository.QrTicketRepository;
import com.fairing.fairplay.qr.util.CodeValidator;
import com.fairing.fairplay.user.entity.Users;
import com.fairing.fairplay.user.repository.UserRepository;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class QrTicketVerificationService {

  private final QrTicketRepository qrTicketRepository;
  private final CodeValidator codeValidator;
  private final UserRepository userRepository;
  private final BoothRepository boothRepository;
  private final PaymentRepository paymentRepository;

  /**
   * 참석자가 회원이 맞는지 검증
   */
  public void validateUser(Users user) {
    if (!userRepository.existsById(user.getUserId())) {
      throw new CustomException(HttpStatus.FORBIDDEN, "티켓 예약자가 회원이 아닙니다. 관리자에게 문의하세요.");
    }
  }

  /**
   * QR 티켓 조회
   */
  public QrTicket findQrTicket(Attendee attendee) {
    return qrTicketRepository.findByAttendee(attendee)
        .orElseThrow(() -> new CustomException(HttpStatus.NOT_FOUND, "예약된 QR 티켓을 찾지 못했습니다."));
  }

  /**
   * 취소·환불된 예약인지 검증. 환불은 예약 상태를 바꾸지 않고 결제 상태만 REFUNDED로 남기므로 결제도 함께 본다.
   */
  public void verifyReservationActive(QrTicket qrTicket) {
    Reservation reservation = qrTicket.getAttendee().getReservation();
    Integer statusId = reservation.getReservationStatusCode().getId();
    boolean cancelled = reservation.isCanceled()
        || statusId == ReservationStatusCodeEnum.CANCELLED.getId()
        || statusId == ReservationStatusCodeEnum.REFUNDED.getId();

    if (cancelled || isFullyRefunded(reservation.getReservationId())) {
      throw new CustomException(HttpStatus.FORBIDDEN, "취소 또는 환불된 예약의 티켓입니다.");
    }
  }

  private boolean isFullyRefunded(Long reservationId) {
    List<Payment> payments = paymentRepository.findByPaymentTargetType_PaymentTargetCodeAndTargetId(
        "RESERVATION", reservationId);
    List<String> statuses = payments.stream()
        .map(payment -> payment.getPaymentStatusCode().getCode())
        .toList();
    return statuses.contains("REFUNDED")
        && !statuses.contains("COMPLETED")
        && !statuses.contains("PARTIAL_REFUNDED");
  }

  /**
   * 스캔 담당자가 이 티켓의 행사에 속하는지 검증. ADMIN은 전체, 행사 관리자는 자기 행사, 부스 관리자는 자기 부스가 있는 행사만 허용한다.
   */
  public void verifyStaffScope(QrTicket qrTicket, CustomUserDetails staff) {
    Event event = qrTicket.getEventSchedule().getEvent();
    boolean allowed = staff != null && switch (String.valueOf(staff.getRoleCode())) {
      case "ADMIN" -> true;
      case "EVENT_MANAGER" -> event.getManager() != null
          && Objects.equals(event.getManager().getUserId(), staff.getUserId());
      case "BOOTH_MANAGER" -> boothRepository.findByBoothAdmin_UserId(staff.getUserId()).stream()
          .anyMatch(booth -> !Boolean.TRUE.equals(booth.getIsDeleted())
              && Objects.equals(booth.getEvent().getEventId(), event.getEventId()));
      default -> false;
    };
    if (!allowed) {
      throw new CustomException(HttpStatus.FORBIDDEN, "담당 행사의 티켓이 아닙니다.");
    }
  }

  /**
   * 코드 검증
   */
  public void verifyQrCode(QrTicket qrTicket, String qrCode) {
    if (!qrTicket.getActive()) {
      throw new CustomException(HttpStatus.BAD_REQUEST, "만료된 QR 티켓입니다.");
    }

    // 관리자가 초기화한 티켓은 저장된 코드가 null이다.
    if (qrTicket.getQrCode() == null || !qrTicket.getQrCode().equals(qrCode)) {
      throw new CustomException(HttpStatus.UNAUTHORIZED, "참석자 정보와 일치하지 않습니다.");
    }
  }

  /**
   * 수동 코드 검증
   */
  public void verifyManualCode(QrTicket qrTicket, String manualCode) {
    codeValidator.validateManualCode(manualCode);

    if (qrTicket.getManualCode() == null || !qrTicket.getManualCode().equals(manualCode)) {
      throw new CustomException(HttpStatus.UNAUTHORIZED, "참석자 정보와 일치하지 않습니다.");
    }
  }
}
