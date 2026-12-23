package com.fairing.fairplay.attendee.repository;

import com.fairing.fairplay.attendee.entity.QAttendee;
import com.fairing.fairplay.event.entity.QEvent;
import com.fairing.fairplay.event.entity.QEventDetail;
import com.fairing.fairplay.reservation.entity.QReservation;
import com.querydsl.core.types.dsl.StringExpression;
import com.querydsl.jpa.JPAExpressions;
import com.querydsl.jpa.impl.JPAQueryFactory;
import jakarta.persistence.EntityManager;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@Slf4j
public class AttendeeRepositoryCustom {

  private static final int RETENTION_MONTHS = 12;

  private final JPAQueryFactory jpaQueryFactory;
  private final EntityManager entityManager;

  /**
   * 행사 종료 후 1년(개인정보 보유 기간)이 지난 참석자의 개인정보를 익명화
   * QR 티켓과 입장 기록이 참석자를 참조하므로 행은 지우지 않는다
   */
  public void anonymizeAttendeesByEventEndDate() {
    QAttendee attendee = QAttendee.attendee;
    QReservation reservation = QReservation.reservation;
    QEvent event = QEvent.event;
    QEventDetail eventDetail = QEventDetail.eventDetail;

    LocalDate retentionLimit = LocalDate.now().minusMonths(RETENTION_MONTHS);

    // (reservation_id, email)이 유니크하므로 참석자 ID를 넣어 서로 다른 값으로 만든다
    StringExpression anonymizedEmail = attendee.id.stringValue()
        .prepend("anonymized-")
        .append("@anonymized.invalid");

    long anonymizedCount = jpaQueryFactory
        .update(attendee)
        .set(attendee.name, "익명")
        .set(attendee.phone, "")
        .set(attendee.email, anonymizedEmail)
        .setNull(attendee.birth)
        .where(
            attendee.email.ne(anonymizedEmail), // 이미 익명화된 참석자는 제외
            attendee.reservation.reservationId.in(
                JPAExpressions.select(reservation.reservationId)
                    .from(reservation)
                    .join(reservation.event, event)
                    .join(event.eventDetail, eventDetail)
                    .where(eventDetail.endDate.before(retentionLimit))
            ))
        .execute();

    entityManager.clear();
    log.info("[Attendee Cleanup] 익명화된 참석자 수: {}", anonymizedCount);
  }
}
