package com.fairing.fairplay.attendee.service;

import com.fairing.fairplay.attendee.dto.AttendeeInfoResponseDto;
import com.fairing.fairplay.attendee.dto.AttendeeListInfoResponseDto;
import com.fairing.fairplay.attendee.dto.AttendeeSaveRequestDto;
import com.fairing.fairplay.attendee.dto.AttendeeUpdateRequestDto;
import com.fairing.fairplay.attendee.entity.Attendee;
import com.fairing.fairplay.attendee.entity.AttendeeTypeCode;
import com.fairing.fairplay.attendee.repository.AttendeeRepository;
import com.fairing.fairplay.attendee.repository.AttendeeRepositoryCustom;
import com.fairing.fairplay.attendee.repository.AttendeeTypeCodeRepository;
import com.fairing.fairplay.attendeeform.entity.AttendeeForm;
import com.fairing.fairplay.common.exception.CustomException;
import com.fairing.fairplay.core.security.CustomUserDetails;
import com.fairing.fairplay.event.entity.Event;
import com.fairing.fairplay.event.repository.EventRepository;
import com.fairing.fairplay.qr.dto.QrTicketEmailTodayRequestDto;
import com.fairing.fairplay.qr.service.QrTicketService;
import com.fairing.fairplay.reservation.entity.Reservation;
import com.fairing.fairplay.reservation.repository.ReservationRepository;
import com.fairing.fairplay.attendeeform.service.AttendeeFormService;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/*참석자 서비스*/
@Service
@RequiredArgsConstructor
@Slf4j
public class AttendeeService {

  private final AttendeeRepository attendeeRepository;
  private final AttendeeTypeCodeRepository attendeeTypeCodeRepository;
  private final AttendeeRepositoryCustom attendeeRepositoryCustom;
  private final AttendeeFormService attendeeFormService;
  private final ReservationRepository reservationRepository;
  private final QrTicketService qrTicketService;
  private final EventRepository eventRepository;

  private static final String ROLE_ADMIN = "ADMIN";
  private static final String ROLE_EVENT_MANAGER = "EVENT_MANAGER";

  // 대표자 정보 저장
  @Transactional
  public AttendeeInfoResponseDto savePrimary(AttendeeSaveRequestDto dto, Long reservationId) {
    if (dto.getAgreeToTerms() == null || !dto.getAgreeToTerms()) {
      throw new CustomException(HttpStatus.BAD_REQUEST, "약관에 대해 동의하지 않았으므로 참석자 등록을 할 수 없습니다.");
    }
    return saveAttendee("PRIMARY", dto, reservationId);
  }

  // 동반자 정보 저장
  @Transactional
  public AttendeeInfoResponseDto saveGuest(String token, AttendeeSaveRequestDto dto) {
    AttendeeForm attendeeForm = attendeeFormService.validateAndUseToken(token);
    if (dto.getAgreeToTerms() == null || !dto.getAgreeToTerms()) {
      throw new CustomException(HttpStatus.BAD_REQUEST, "약관에 대해 동의하지 않았으므로 참석자 등록을 할 수 없습니다.");
    }
    AttendeeInfoResponseDto attendeeInfoResponseDto = saveAttendee("GUEST", dto,
        attendeeForm.getReservation().getReservationId());
    attendeeFormService.updateAttendeeForm(attendeeForm);

    LocalDate today = LocalDate.now();
    LocalDate reservationDate = attendeeForm.getReservation().getCreatedAt().toLocalDate();
    LocalDate scheduleDate = attendeeForm.getReservation().getSchedule().getDate();
    if (reservationDate.isEqual(today) && scheduleDate.isEqual(today)) {
      QrTicketEmailTodayRequestDto qrTicketEmailTodayRequestDto = QrTicketEmailTodayRequestDto
          .builder()
          .attendeeId(attendeeInfoResponseDto.getAttendeeId())
          .reservationId(attendeeInfoResponseDto.getReservationId())
          .build();
      qrTicketService.sendEmailGuest(qrTicketEmailTodayRequestDto);
    }
    return attendeeInfoResponseDto;
  }

  // 참석자 전체 조회
  public AttendeeListInfoResponseDto findAll(Long reservationId, CustomUserDetails userDetails) {
    Reservation reservation = findReservation(reservationId);

    if (userDetails == null) {
      throw new CustomException(HttpStatus.UNAUTHORIZED, "참석자 목록을 조회할 권한이 없습니다.");
    }
    Long userId = userDetails.getUserId();

    // 참석자 조회 요청한 사용자와 예매 대표자가 일치하는 지 조회
    if (!Objects.equals(reservation.getUser().getUserId(), userId)) {
      throw new CustomException(HttpStatus.FORBIDDEN, "현재 사용자와 예매 대표자가 일치하지 않으므로 조회할 권한이 없습니다.");
    }

    List<Attendee> attendees = attendeeRepository.findAllByReservation_ReservationIdOrderByIdAsc(
        reservationId);

    List<AttendeeInfoResponseDto> result = attendees.stream()
        .map(this::buildAttendeeInfoResponse)
        .toList();

    return AttendeeListInfoResponseDto.builder()
        .reservationId(reservationId)
        .attendees(result)
        .build();
  }

  // 참석자 단건 조회
  public Attendee findById(Long attendeeId) {
    return attendeeRepository.findById(attendeeId).orElseThrow(
        () -> new CustomException(HttpStatus.NOT_FOUND, "참석자가 조회되지 않습니다.")
    );
  }

  // 해당 예약에 참석자가 존재하는지 확인 (중복 처리 방지)
  public boolean existsByReservationId(Long reservationId) {
    return attendeeRepository.existsByReservation_ReservationId(reservationId);
  }

  // 동반자 정보 수정
  @Transactional
  public AttendeeInfoResponseDto updateAttendee(Long attendeeId, AttendeeUpdateRequestDto dto,
      CustomUserDetails userDetails) {
    if (userDetails == null) {
      throw new CustomException(HttpStatus.UNAUTHORIZED, "참석자 정보를 수정할 권한이 없습니다.");
    }
    Long userId = userDetails.getUserId();

    // 예약 있는지 조회
    Reservation reservation = findReservation(dto.getReservationId());

    // 대표자와 현재 수정 요청한 요청자의 ID 비교
    if (!Objects.equals(reservation.getUser().getUserId(), userId)) {
      throw new CustomException(HttpStatus.FORBIDDEN, "현재 사용자와 예매 대표자가 일치하지 않으므로 수정할 권한이 없습니다.");
    }

    // 참석자 정보 조회 -> 예약ID + 참석자ID
    Attendee attendee = attendeeRepository.findByIdAndReservation_ReservationId(attendeeId,
            reservation.getReservationId())
        .orElseThrow(() -> new CustomException(HttpStatus.NOT_FOUND, "참석자 정보를 조회할 수 없습니다."));

    // 수정하려는 정보가 대표자일 경우 수정 불가하므로 예외 발생
    if (AttendeeTypeCode.PRIMARY.equals(attendee.getAttendeeTypeCode().getCode().trim())) {
      throw new CustomException(HttpStatus.BAD_REQUEST, "대표자 정보는 수정할 수 없습니다.");
    }

    // 정보 변경
    attendee.setEmail(dto.getEmail());
    attendee.setPhone(dto.getPhone());
    attendee.setName(dto.getName());
    attendee.setBirth(dto.getBirth());

    return buildAttendeeInfoResponse(attendee);
  }

  // 행사별 예약자 명단 조회 (행사 관리자)
  public List<AttendeeInfoResponseDto> getAttendeesByEvent(Long eventId,
      CustomUserDetails userDetails) {
    // eventId 유효성 검사
    if (eventId == null || eventId <= 0) {
      throw new CustomException(HttpStatus.BAD_REQUEST, "유효하지 않은 행사 ID입니다.");
    }
    requireEventAttendeeReadAccess(eventId, userDetails);

    List<Attendee> attendees = attendeeRepository.findByEventId(eventId);
    return attendees.stream()
        .map(this::buildAttendeeInfoResponse)
        .toList();
  }

  // 행사 종료 후 1년이 지난 참석자 정보 익명화
  @Transactional
  public void anonymizeOldAttendees() {
    attendeeRepositoryCustom.anonymizeAttendeesByEventEndDate();
  }

  // DB save 로직 분리
  private AttendeeInfoResponseDto saveAttendee(String attendeeType, AttendeeSaveRequestDto dto,
      Long reservationId) {
    log.info("[AttendeeService] saveAttendee 시작 - 요청된 reservationId: {}", reservationId);

    AttendeeTypeCode attendeeTypeCode = attendeeTypeCodeRepository.findByCode(attendeeType)
        .orElseThrow(() -> new CustomException(HttpStatus.BAD_REQUEST,
            "잘못된 참석자 유형 값입니다. 입력값: " + attendeeType));

    // 폼과 연결된 예약건
    Reservation reservation = findReservation(reservationId);

    log.info("[AttendeeService] 찾은 reservation - reservationId: {}, eventId: {}, scheduleId: {}",
        reservation.getReservationId(), reservation.getEvent().getEventId(),
        reservation.getSchedule() != null ? reservation.getSchedule().getScheduleId() : null);

    if (dto.getBirth() == null) {
      throw new CustomException(HttpStatus.BAD_REQUEST, "참석자의 생년월일 정보가 누락되었습니다.");
    }

    // 회원일 경우 - 예약과 회원 연결 확인
    if (attendeeTypeCode.getCode().equals("PRIMARY")) {
      if (reservation.getUser() == null || reservation.getUser().getUserId() == null) {
        throw new CustomException(HttpStatus.INTERNAL_SERVER_ERROR, "예약과 연결된 회원 정보가 없습니다.");
      }
      LocalDate reservationUserBirthday = reservation.getUser().getBirthday();
      if (reservationUserBirthday == null) {
        throw new CustomException(HttpStatus.BAD_REQUEST, "예약자의 생년월일 정보가 누락되었습니다.");
      }
      if (!reservationUserBirthday.isEqual(dto.getBirth())) {
        throw new CustomException(HttpStatus.BAD_REQUEST, "저장된 회원의 생년월일 정보와 일치하지 않습니다.");
      }
    }

    Attendee attendee = Attendee.builder()
        .name(dto.getName())
        .attendeeTypeCode(attendeeTypeCode)
        .phone(dto.getPhone())
        .email(dto.getEmail())
        .birth(dto.getBirth())  // User의 birthday를 Attendee의 birth로 매핑
        .agreeToTerms(dto.getAgreeToTerms())
        .reservation(reservation)
        .build();
    Attendee savedAttendee = attendeeRepository.save(attendee);

    log.info("[AttendeeService] attendee 저장 완료 - attendeeId: {}, reservationId: {}",
        savedAttendee.getId(), savedAttendee.getReservation().getReservationId());

    return buildAttendeeInfoResponse(savedAttendee);
  }

  private AttendeeInfoResponseDto buildAttendeeInfoResponse(Attendee attendee) {
    return AttendeeInfoResponseDto.builder()
        .attendeeId(attendee.getId())
        .reservationId(attendee.getReservation().getReservationId())
        .name(attendee.getName())
        .email(attendee.getEmail())
        .phone(attendee.getPhone())
        .birth(attendee.getBirth())
        .agreeToTerms(attendee.getAgreeToTerms())
        .build();
  }

  private Reservation findReservation(Long reservationId) {
    return reservationRepository.findById(reservationId).orElseThrow(
        () -> new CustomException(HttpStatus.NOT_FOUND, "예약 정보를 조회할 수 없습니다."));
  }

  private void requireEventAttendeeReadAccess(Long eventId, CustomUserDetails userDetails) {
    if (userDetails == null || userDetails.getUserId() == null) {
      throw new AccessDeniedException("로그인이 필요합니다.");
    }

    String roleCode = userDetails.getRoleCode();
    if (ROLE_ADMIN.equals(roleCode)) {
      return;
    }
    if (!ROLE_EVENT_MANAGER.equals(roleCode)) {
      throw new AccessDeniedException("행사별 예약자 명단을 조회할 권한이 없습니다.");
    }

    Event event = eventRepository.findById(eventId)
        .orElseThrow(() -> new CustomException(HttpStatus.NOT_FOUND, "행사를 조회할 수 없습니다."));
    if (event.getManager() == null
        || event.getManager().getUserId() == null
        || !event.getManager().getUserId().equals(userDetails.getUserId())) {
      throw new AccessDeniedException("행사별 예약자 명단을 조회할 권한이 없습니다.");
    }
  }
}
