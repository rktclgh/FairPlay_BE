package com.fairing.fairplay.payment.service;

import com.fairing.fairplay.attendeeform.dto.AttendeeFormSaveRequestDto;
import com.fairing.fairplay.attendeeform.dto.AttendeeFormSaveResponseDto;
import com.fairing.fairplay.banner.entity.BannerApplication;
import com.fairing.fairplay.banner.entity.BannerPaymentStatus;
import com.fairing.fairplay.banner.repository.BannerApplicationRepository;
import com.fairing.fairplay.booth.entity.Booth;
import com.fairing.fairplay.booth.entity.BoothApplication;
import com.fairing.fairplay.booth.repository.BoothApplicationRepository;
import com.fairing.fairplay.booth.repository.BoothRepository;
import com.fairing.fairplay.common.exception.CustomException;
import com.fairing.fairplay.core.email.service.PaymentCompletionEmailService;
import com.fairing.fairplay.core.security.CustomUserDetails;
import com.fairing.fairplay.event.entity.Event;
import com.fairing.fairplay.event.repository.EventRepository;
import com.fairing.fairplay.notification.dto.NotificationRequestDto;
import com.fairing.fairplay.notification.service.NotificationService;
import com.fairing.fairplay.payment.dto.PaymentRequestDto;
import com.fairing.fairplay.payment.dto.PaymentResponseDto;
import com.fairing.fairplay.payment.entity.Payment;
import com.fairing.fairplay.payment.entity.PaymentStatusCode;
import com.fairing.fairplay.payment.entity.PaymentTargetType;
import com.fairing.fairplay.payment.entity.PaymentTypeCode;
import com.fairing.fairplay.payment.repository.*;
import com.fairing.fairplay.reservation.dto.ReservationRequestDto;
import com.fairing.fairplay.reservation.entity.Reservation;
import com.fairing.fairplay.reservation.repository.ReservationRepository;
import com.fairing.fairplay.reservation.repository.ReservationStatusCodeRepository;
import com.fairing.fairplay.reservation.service.ReservationService;
import com.fairing.fairplay.attendeeform.service.AttendeeFormAttendeeService;
import com.fairing.fairplay.ticket.entity.EventSchedule;
import com.fairing.fairplay.ticket.entity.ScheduleTicket;
import com.fairing.fairplay.ticket.entity.ScheduleTicketId;
import com.fairing.fairplay.ticket.entity.Ticket;
import com.fairing.fairplay.ticket.repository.EventScheduleRepository;
import com.fairing.fairplay.ticket.repository.ScheduleTicketRepository;
import com.fairing.fairplay.ticket.repository.TicketRepository;
import com.fairing.fairplay.user.entity.Users;
import com.fairing.fairplay.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Random;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class PaymentService {

    private static final String IMP_UID_LOCK_PREFIX = "payment:impUid:lock:";
    private static final Duration IMP_UID_LOCK_TTL = Duration.ofSeconds(90);
    private static final DefaultRedisScript<Long> RELEASE_IMP_UID_LOCK_SCRIPT = new DefaultRedisScript<>(
            """
                    if redis.call('get', KEYS[1]) == ARGV[1] then
                        return redis.call('del', KEYS[1])
                    end
                    return 0
                    """,
            Long.class);

    private final PaymentRepository paymentRepository;
    private final RefundRepository refundRepository;
    private final EventRepository eventRepository;
    private final ReservationRepository reservationRepository;
    private final UserRepository userRepository;

    private final PaymentStatusCodeRepository paymentStatusCodeRepository;
    private final PaymentTypeCodeRepository paymentTypeCodeRepository;
    private final PaymentTargetTypeRepository paymentTargetTypeRepository;

    // 결제 완료 후 후속 처리를 위한 추가 레포지토리
    private final ReservationStatusCodeRepository reservationStatusCodeRepository;

    // 예매 생성을 위한 추가 의존성
    private final TicketRepository ticketRepository;
    private final EventScheduleRepository eventScheduleRepository;
    private final ScheduleTicketRepository scheduleTicketRepository;

    // 알림 서비스
    private final NotificationService notificationService;

    // 결제 완료 이메일 서비스
    private final PaymentCompletionEmailService paymentCompletionEmailService;

    // 예약 서비스 (티켓 생성용)
    private final ReservationService reservationService;

    // 부스 신청 정보 조회를 위한 레포지토리
    private final BoothApplicationRepository boothApplicationRepository;
    private final BoothRepository boothRepository;
    
    // 배너 신청 정보 조회를 위한 레포지토리
    private final BannerApplicationRepository bannerApplicationRepository;

    // 참석자 생성 및 폼 링크 생성
    private final AttendeeFormAttendeeService attendeeFormAttendeeService;

    private final IamportPaymentVerifier iamportPaymentVerifier;
    private final ReservationPaymentIntentStore reservationPaymentIntentStore;
    private final StringRedisTemplate redisTemplate;
    private final PlatformTransactionManager transactionManager;

    // 결제 요청 정보 저장 (예약/부스/광고 통합)
    @Transactional
    public PaymentResponseDto savePayment(PaymentRequestDto paymentRequestDto, Long userId) {
        // 디버깅용 로그
        System.out.println("🔵 [PaymentService] savePayment - scheduleId: " + paymentRequestDto.getScheduleId() + 
                ", ticketId: " + paymentRequestDto.getTicketId());
        
        // 1. 요청 데이터 유효성 검증
        validatePaymentRequest(paymentRequestDto);

        Users user = userRepository.findById(userId)
                .orElseThrow(() -> new IllegalArgumentException("사용자를 찾을 수 없습니다."));

        // 이벤트는 선택적 (광고 결제 등은 이벤트와 무관할 수 있음)
        Event event = null;
        if (paymentRequestDto.getPaymentTargetType() != null && !paymentRequestDto.getPaymentTargetType().equals("AD")) {
            if (paymentRequestDto.getEventId() != null) {
                event = eventRepository.findById(paymentRequestDto.getEventId())
                        .orElseThrow(() -> new IllegalArgumentException("이벤트를 찾을 수 없습니다."));
            }
        }

        // 결제 타겟 유형 확인(예약, 부스, 광고)
        PaymentTargetType paymentTargetType = paymentTargetTypeRepository
                .findByPaymentTargetCode(paymentRequestDto.getPaymentTargetType())
                .orElseThrow(() -> new IllegalArgumentException("유효하지 않은 결제 대상 타입입니다: " + paymentRequestDto.getPaymentTargetType()));
        validatePaymentTargetCreationPermission(paymentTargetType, paymentRequestDto.getTargetId(), user);

        // 부스/배너 신청 결제는 금액과 행사를 클라이언트가 아니라 신청 정보에서 가져온다.
        ApplicationCharge applicationCharge = resolveApplicationCharge(
                paymentTargetType.getPaymentTargetCode(), paymentRequestDto.getTargetId(), false);
        if (applicationCharge != null) {
            validateClientAmount(paymentRequestDto, applicationCharge.amount());
            event = applicationCharge.event();
        }

        // merchantUid는 외부에서 제공되거나 자체 생성
        String merchantUid = paymentRequestDto.getMerchantUid() != null
                ? paymentRequestDto.getMerchantUid()
                : generateMerchantUid(paymentRequestDto.getPaymentTargetType());
        ReservationPaymentIntent reservationIntent = validateReservationPaymentIntentRequest(
                paymentRequestDto, paymentTargetType, event, userId, merchantUid);

        // 결제 방법
        PaymentTypeCode paymentTypeCode = paymentTypeCodeRepository.getReferenceByCode("CARD");
        // 결제 상태
        PaymentStatusCode paymentStatusCode = paymentStatusCodeRepository.getReferenceByCode("PENDING");

        BigDecimal price;
        BigDecimal amount;
        if (reservationIntent != null) {
            price = unitPriceFrom(reservationIntent);
            amount = reservationIntent.amount();
        } else if (applicationCharge != null) {
            price = applicationCharge.amount();
            amount = applicationCharge.amount();
        } else {
            price = paymentRequestDto.getPrice();
            amount = price.multiply(new BigDecimal(paymentRequestDto.getQuantity()));
        }

        // 결제 후 메인 데이터 생성

        Payment payment = Payment.builder()
                .event(event)
                .user(user)
                .paymentTargetType(paymentTargetType)
                .targetId(paymentRequestDto.getTargetId()) // DTO에서 제공된 경우에만 설정
                .merchantUid(merchantUid)
                .quantity(applicationCharge != null ? Integer.valueOf(1) : paymentRequestDto.getQuantity())
                .price(price)
                .amount(amount)
                .pgProvider(paymentRequestDto.getPgProvider())
                .paymentTypeCode(paymentTypeCode)
                .paymentStatusCode(paymentStatusCode) // 초기 상태: PENDING
                .requestedAt(LocalDateTime.now())
                .build();

        Payment saved = paymentRepository.save(payment);
        if (reservationIntent != null) {
            reservationPaymentIntentStore.save(reservationIntent);
        }
        return PaymentResponseDto.fromEntity(saved);
    }

    // 무료 티켓 직접 처리 (PG사 연동 없음)
    public PaymentResponseDto processFreeTicket(PaymentRequestDto paymentRequestDto, Long userId) {
        // 1. 요청 데이터 유효성 검증
        validatePaymentRequest(paymentRequestDto);

        // 2. 무료 티켓인지 확인
        BigDecimal totalAmount = paymentRequestDto.getPrice().multiply(new BigDecimal(paymentRequestDto.getQuantity()));
        if (totalAmount.compareTo(BigDecimal.ZERO) != 0) {
            throw new IllegalArgumentException("무료 티켓이 아닙니다. 금액: " + totalAmount);
        }

        PaymentCompletionResult result = writeTransactionTemplate().execute(status -> {
            // 3. 결제 정보 저장 (PENDING 상태)
            savePayment(paymentRequestDto, userId);

            // 4. 즉시 완료 처리 (PG사 연동 없이)
            Payment payment = paymentRepository.findByMerchantUid(paymentRequestDto.getMerchantUid())
                    .orElseThrow(() -> new IllegalArgumentException("결제 정보가 없습니다: " + paymentRequestDto.getMerchantUid()));

            // 클라이언트가 보낸 0원이 아니라 서버가 저장한 금액이 0원일 때만 PG 없이 완료한다.
            if (payment.getAmount() == null || payment.getAmount().signum() != 0) {
                throw new IllegalArgumentException("무료 결제 대상이 아닙니다.");
            }

            // 5. 결제 완료 상태로 변경
            PaymentStatusCode completedStatus = paymentStatusCodeRepository.findByCode("COMPLETED")
                    .orElseThrow(() -> new IllegalStateException("COMPLETED 상태 코드를 찾을 수 없습니다."));

            payment.setPaymentStatusCode(completedStatus);
            payment.setPaidAt(LocalDateTime.now());
            // 무료 티켓의 경우 imp_uid는 "FREE_" + merchantUid 형태로 설정
            payment.setImpUid("FREE_" + payment.getMerchantUid());

            Payment savedPaymentEntity = paymentRepository.save(payment);

            // 6. 결제 완료 후 후속 처리 (예약 생성 등) - PaymentRequestDto의 scheduleId, ticketId 전달
            PaymentCompletionNotification notification = processPaymentCompletionActions(
                    savedPaymentEntity, paymentRequestDto.getScheduleId(), paymentRequestDto.getTicketId());
            return new PaymentCompletionResult(
                    PaymentResponseDto.fromEntity(savedPaymentEntity),
                    savedPaymentEntity.getMerchantUid(),
                    null,
                    notification);
        });
        if (result.notification() != null) {
            dispatchPaymentCompletionNotification(result.notification());
        }
        if (isReservationPaymentResult(result)) {
            reservationPaymentIntentStore.delete(result.merchantUid(), userId);
        }

        return result.response();
    }

    // 티켓 결제 완료 처리 (PG사 결제 후 호출)
    public PaymentResponseDto completePayment(PaymentRequestDto paymentRequestDto) {
        return completePaymentInternal(paymentRequestDto, null, null);
    }

    // 티켓 결제 완료 처리 (PG사 결제 후 호출)
    public PaymentResponseDto completePayment(PaymentRequestDto paymentRequestDto, CustomUserDetails userDetails) {
        return completePaymentInternal(paymentRequestDto, userDetails, null);
    }

    public PaymentResponseDto completePublicPayment(PaymentRequestDto paymentRequestDto, String expectedTargetType) {
        if (!"BOOTH_APPLICATION".equals(expectedTargetType) && !"BANNER_APPLICATION".equals(expectedTargetType)) {
            throw new IllegalArgumentException("공개 결제 완료는 부스 또는 배너 신청에만 사용 가능합니다.");
        }
        return completePaymentInternal(paymentRequestDto, null, expectedTargetType);
    }

    private PaymentResponseDto completePaymentInternal(
            PaymentRequestDto paymentRequestDto,
            CustomUserDetails userDetails,
            String expectedPublicTargetType
    ) {
        if (paymentRequestDto == null) {
            throw new IllegalArgumentException("결제 요청 데이터가 없습니다.");
        }
        if (userDetails == null && expectedPublicTargetType == null) {
            throw new AccessDeniedException("인증되지 않은 사용자입니다.");
        }
        if (paymentRequestDto.getImpUid() == null || paymentRequestDto.getImpUid().isBlank()) {
            throw new IllegalArgumentException("impUid는 필수입니다.");
        }

        String lockToken = acquireImpUidLock(paymentRequestDto.getImpUid());
        try {
            PaymentCompletionSnapshot snapshot = loadCompletionSnapshot(paymentRequestDto, userDetails, expectedPublicTargetType);
            IamportPaymentInfo paymentInfo = validatePaymentWithIamportSnapshot(paymentRequestDto.getImpUid(), snapshot);
            return completePaymentAfterPgVerification(
                    paymentRequestDto, userDetails, expectedPublicTargetType, snapshot.reservationIntent(), paymentInfo);
        } finally {
            releaseImpUidLock(paymentRequestDto.getImpUid(), lockToken);
        }
    }

    private PaymentCompletionSnapshot loadCompletionSnapshot(
            PaymentRequestDto paymentRequestDto,
            CustomUserDetails userDetails,
            String expectedPublicTargetType
    ) {
        return readOnlyTransactionTemplate().execute(status -> {
            Payment paymentSnapshot = paymentRepository.findByMerchantUid(paymentRequestDto.getMerchantUid())
                    .orElseThrow(() -> new IllegalArgumentException("결제 정보가 없습니다: " + paymentRequestDto.getMerchantUid()));
            validateCompletionEligibility(paymentSnapshot, paymentRequestDto, userDetails, expectedPublicTargetType);
            validateApplicationCompletion(paymentSnapshot, false);
            ReservationPaymentIntent reservationIntentSnapshot = validateReservationCompletionRequest(
                    paymentSnapshot, paymentRequestDto, userDetails);
            return PaymentCompletionSnapshot.from(paymentSnapshot, reservationIntentSnapshot);
        });
    }

    private PaymentResponseDto completePaymentAfterPgVerification(
            PaymentRequestDto paymentRequestDto,
            CustomUserDetails userDetails,
            String expectedPublicTargetType,
            ReservationPaymentIntent reservationIntentSnapshot,
            IamportPaymentInfo paymentInfo
    ) {
        PaymentCompletionResult result = writeTransactionTemplate().execute(status -> {
            Payment payment = paymentRepository.findByMerchantUidForUpdate(paymentRequestDto.getMerchantUid())
                    .orElseThrow(() -> new IllegalArgumentException("결제 정보가 없습니다: " + paymentRequestDto.getMerchantUid()));
            validateCompletionEligibility(payment, paymentRequestDto, userDetails, expectedPublicTargetType);
            validateApplicationCompletion(payment, true);
            ReservationPaymentIntent reservationIntent = validateReservationCompletionRequest(
                    payment, paymentRequestDto, userDetails);
            validateReservationIntentUnchanged(reservationIntentSnapshot, reservationIntent);
            validatePaymentWithIamportInfo(paymentRequestDto.getImpUid(), payment, paymentInfo);

            PaymentStatusCode completedStatus = paymentStatusCodeRepository.findByCode("COMPLETED")
                    .orElseThrow(() -> new IllegalStateException("COMPLETED 상태 코드를 찾을 수 없습니다."));

            payment.setImpUid(paymentRequestDto.getImpUid());
            payment.setPaymentStatusCode(completedStatus);
            payment.setPaidAt(LocalDateTime.now());

            Payment savedPayment = paymentRepository.save(payment);

            System.out.println("🔵 [PaymentService] completePayment - 받은 scheduleId: " + paymentRequestDto.getScheduleId() +
                    ", ticketId: " + paymentRequestDto.getTicketId());
            Long completionScheduleId = reservationIntent != null ? reservationIntent.scheduleId() : paymentRequestDto.getScheduleId();
            Long completionTicketId = reservationIntent != null ? reservationIntent.ticketId() : paymentRequestDto.getTicketId();
            PaymentCompletionNotification notification = processPaymentCompletionActions(
                    savedPayment, completionScheduleId, completionTicketId);

            Payment updatedPayment = paymentRepository.findById(savedPayment.getPaymentId())
                    .orElse(savedPayment);

            System.out.println("🟢 [PaymentService] completePayment 반환 - paymentId: " + updatedPayment.getPaymentId() +
                    ", targetId: " + updatedPayment.getTargetId());

            return new PaymentCompletionResult(
                    PaymentResponseDto.fromEntity(updatedPayment),
                    payment.getMerchantUid(),
                    reservationIntent,
                    notification);
        });
        if (result.reservationIntent() != null) {
            reservationPaymentIntentStore.delete(result.merchantUid(), result.reservationIntent().userId());
        }
        if (result.notification() != null) {
            dispatchPaymentCompletionNotification(result.notification());
        }
        return result.response();
    }

    private boolean isReservationPaymentResult(PaymentCompletionResult result) {
        return result.notification() != null && result.notification().reservationId() != null;
    }

    private TransactionTemplate readOnlyTransactionTemplate() {
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        template.setReadOnly(true);
        return template;
    }

    private TransactionTemplate writeTransactionTemplate() {
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return template;
    }

    private record PaymentCompletionResult(
            PaymentResponseDto response,
            String merchantUid,
            ReservationPaymentIntent reservationIntent,
            PaymentCompletionNotification notification
    ) {
    }

    private record PaymentCompletionNotification(
            Long paymentId,
            Long reservationId
    ) {
    }

    private void validateCompletionEligibility(
            Payment payment,
            PaymentRequestDto paymentRequestDto,
            CustomUserDetails userDetails,
            String expectedPublicTargetType
    ) {
        if (expectedPublicTargetType == null) {
            Long paymentUserId = payment.getUser() != null ? payment.getUser().getUserId() : null;
            if (!Objects.equals(paymentUserId, userDetails.getUserId())) {
                throw new AccessDeniedException("본인 결제만 완료할 수 있습니다.");
            }
        } else {
            validatePublicCompletionTargetType(payment, expectedPublicTargetType);
        }

        String currentStatus = payment.getPaymentStatusCode() != null ? payment.getPaymentStatusCode().getCode() : null;
        if (!"PENDING".equals(currentStatus)) {
            throw new IllegalStateException("대기 상태 결제만 완료할 수 있습니다: " + currentStatus);
        }

        boolean duplicateImpUid = paymentRepository.existsByImpUidAndPaymentStatusCode_CodeAndMerchantUidNot(
                paymentRequestDto.getImpUid(), "COMPLETED", payment.getMerchantUid());
        if (duplicateImpUid) {
            throw new IllegalStateException("이미 사용된 결제 ID입니다: " + paymentRequestDto.getImpUid());
        }
    }

    private record ApplicationCharge(Event event, BigDecimal amount) {
    }

    /**
     * 부스/배너 신청 결제의 서버 기준 금액을 구한다. 승인되었고 아직 결제되지 않은 신청만 허용한다.
     * 신청 결제가 아니면 null을 반환한다.
     */
    private ApplicationCharge resolveApplicationCharge(String targetCode, Long applicationId, boolean lock) {
        boolean booth = "BOOTH_APPLICATION".equals(targetCode);
        if (!booth && !"BANNER_APPLICATION".equals(targetCode)) {
            return null;
        }
        if (applicationId == null) {
            throw new IllegalArgumentException("신청 ID가 필요합니다.");
        }

        Event event;
        Integer charge;
        String applicationStatus;
        boolean unpaid;
        if (booth) {
            BoothApplication application = (lock
                    ? boothApplicationRepository.findByIdForUpdate(applicationId)
                    : boothApplicationRepository.findById(applicationId))
                    .orElseThrow(() -> new IllegalArgumentException("부스 신청 정보를 찾을 수 없습니다."));
            event = application.getEvent();
            charge = application.getBoothType() != null ? application.getBoothType().getPrice() : null;
            applicationStatus = application.getBoothApplicationStatusCode() != null
                    ? application.getBoothApplicationStatusCode().getCode() : null;
            unpaid = application.getBoothPaymentStatusCode() != null
                    && "PENDING".equals(application.getBoothPaymentStatusCode().getCode());
        } else {
            BannerApplication application = (lock
                    ? bannerApplicationRepository.findByIdForUpdate(applicationId)
                    : bannerApplicationRepository.findById(applicationId))
                    .orElseThrow(() -> new IllegalArgumentException("배너 신청 정보를 찾을 수 없습니다."));
            event = application.getEvent();
            charge = application.getTotalAmount();
            applicationStatus = application.getStatusCode() != null ? application.getStatusCode().getCode() : null;
            unpaid = application.getPaymentStatus() == BannerPaymentStatus.PENDING;
        }

        if (!"APPROVED".equals(applicationStatus)) {
            throw new IllegalStateException("승인된 신청만 결제할 수 있습니다.");
        }
        if (!unpaid || paymentRepository
                .existsByTargetIdAndPaymentTargetType_PaymentTargetCodeAndPaymentStatusCode_Code(
                        applicationId, targetCode, "COMPLETED")) {
            throw new IllegalStateException("이미 결제되었거나 취소된 신청입니다.");
        }
        if (charge == null) {
            throw new IllegalStateException("신청의 결제 금액 정보가 없습니다.");
        }
        BigDecimal amount = BigDecimal.valueOf(charge);
        validatePaymentAmount(amount);
        return new ApplicationCharge(event, amount);
    }

    private void validateClientAmount(PaymentRequestDto paymentRequestDto, BigDecimal expectedAmount) {
        BigDecimal requested = paymentRequestDto.getPrice()
                .multiply(BigDecimal.valueOf(paymentRequestDto.getQuantity()));
        if (requested.compareTo(expectedAmount) != 0) {
            throw new IllegalArgumentException("신청 금액과 결제 요청 가격이 일치하지 않습니다.");
        }
        if (paymentRequestDto.getAmount() != null && paymentRequestDto.getAmount().compareTo(expectedAmount) != 0) {
            throw new IllegalArgumentException("신청 금액과 결제 요청 총액이 일치하지 않습니다.");
        }
    }

    // 저장된 결제 금액이 현재 신청 금액과 같은지 확인 (PG 금액은 저장된 결제 금액과 비교된다)
    private void validateApplicationCompletion(Payment payment, boolean lock) {
        String targetCode = payment.getPaymentTargetType() != null
                ? payment.getPaymentTargetType().getPaymentTargetCode()
                : null;
        ApplicationCharge charge = resolveApplicationCharge(targetCode, payment.getTargetId(), lock);
        if (charge != null
                && (payment.getAmount() == null || payment.getAmount().compareTo(charge.amount()) != 0)) {
            throw new IllegalStateException("신청 금액과 결제 금액이 일치하지 않습니다.");
        }
    }

    private String acquireImpUidLock(String impUid) {
        String lockKey = impUidLockKey(impUid);
        String lockToken = UUID.randomUUID().toString();
        Boolean acquired = redisTemplate.opsForValue().setIfAbsent(lockKey, lockToken, IMP_UID_LOCK_TTL);
        if (!Boolean.TRUE.equals(acquired)) {
            throw new IllegalStateException("결제 ID 처리 중입니다: " + impUid);
        }
        return lockToken;
    }

    private void releaseImpUidLock(String impUid, String lockToken) {
        try {
            redisTemplate.execute(RELEASE_IMP_UID_LOCK_SCRIPT, Collections.singletonList(impUidLockKey(impUid)), lockToken);
        } catch (Exception e) {
            System.err.println("결제 ID 락 해제 실패 - impUid: " + impUid + ", error: " + e.getMessage());
        }
    }

    private String impUidLockKey(String impUid) {
        return IMP_UID_LOCK_PREFIX + impUid;
    }

    private void validatePublicCompletionTargetType(Payment payment, String expectedTargetType) {
        String actualTargetType = payment.getPaymentTargetType() != null
                ? payment.getPaymentTargetType().getPaymentTargetCode()
                : null;
        if (!Objects.equals(actualTargetType, expectedTargetType)) {
            throw new AccessDeniedException("허용되지 않은 공개 결제 완료 대상입니다.");
        }
    }

    private boolean isReservationPayment(Payment payment) {
        String targetType = payment.getPaymentTargetType() != null
                ? payment.getPaymentTargetType().getPaymentTargetCode()
                : null;
        return "RESERVATION".equals(targetType);
    }

    // 티켓 결제 전체 조회 (전체 관리자, 행사 관리자)
    @Transactional(readOnly = true)
    public List<PaymentResponseDto> getAllPayments(Long eventId, CustomUserDetails userDetails) {
        if (userDetails == null) {
            throw new IllegalArgumentException("인증되지 않은 사용자입니다.");
        }

        Long userId = userDetails.getUserId();
        String roleCode = userDetails.getRoleCode();

        List<Payment> payments = new ArrayList<>();

        if ("ADMIN".equals(roleCode)) {
            // 전체 관리자: 모든 결제 조회
            if (eventId != null) {
                payments = paymentRepository.findByEvent_EventId(eventId);
            } else {
                payments = paymentRepository.findAll();
            }
        } else if ("EVENT_MANAGER".equals(roleCode)) {
            // 행사 관리자: 특정 이벤트의 결제만 조회
            if (eventId == null) {
                throw new IllegalArgumentException("행사 관리자는 eventId가 필요합니다.");
            }
            Event event = eventRepository.findById(eventId)
                    .orElseThrow(() -> new IllegalArgumentException("이벤트를 찾을 수 없습니다."));
            if (!isManagedBy(event, userId)) {
                throw new AccessDeniedException("담당 행사 결제만 조회할 수 있습니다.");
            }
            payments = paymentRepository.findByEvent_EventId(eventId);
        } else {
            throw new AccessDeniedException("결제 전체 조회 권한이 없습니다.");
        }

        return PaymentResponseDto.fromEntityList(payments);
    }

    // 나의 티켓 결제 목록 조회
    @Transactional(readOnly = true)
    public List<PaymentResponseDto> getMyPayments(Long userId) {
        List<Payment> payments = paymentRepository.findByUserIdWithEventInfo(userId);
        
        // 환불된 결제 제외
        List<Payment> activePayments = payments.stream()
                .filter(payment -> !"REFUNDED".equals(payment.getPaymentStatusCode().getCode()))
                .toList();
        
        return PaymentResponseDto.fromEntityList(activePayments);
    }

    // merchantUid로 결제 정보 조회
    @Transactional(readOnly = true)
    public Payment findByMerchantUid(String merchantUid) {
        return paymentRepository.findByMerchantUid(merchantUid).orElse(null);
    }

    // 결제의 targetId 업데이트
    @Transactional
    public void updatePaymentTargetId(String merchantUid, Long targetId, CustomUserDetails userDetails) {
        if (userDetails == null) {
            throw new AccessDeniedException("인증되지 않은 사용자입니다.");
        }

        Payment payment = paymentRepository.findByMerchantUid(merchantUid)
                .orElseThrow(() -> new IllegalArgumentException("결제 정보를 찾을 수 없습니다: " + merchantUid));

        validatePaymentTargetUpdatePermission(payment, targetId, userDetails);

        payment.setTargetId(targetId);
        paymentRepository.save(payment);
    }

    private void validatePaymentTargetUpdatePermission(Payment payment, Long requestedTargetId, CustomUserDetails userDetails) {
        Long currentTargetId = payment.getTargetId();
        if (currentTargetId != null && !Objects.equals(currentTargetId, requestedTargetId)) {
            throw new AccessDeniedException("이미 다른 대상에 연결된 결제입니다.");
        }

        String roleCode = userDetails.getRoleCode();
        if ("ADMIN".equals(roleCode)) {
            return;
        }

        if ("COMMON".equals(roleCode)) {
            Long paymentUserId = payment.getUser() != null ? payment.getUser().getUserId() : null;
            if (Objects.equals(paymentUserId, userDetails.getUserId())) {
                validateCommonTargetOwnership(payment, requestedTargetId, userDetails.getUserId());
                return;
            }
            throw new AccessDeniedException("본인 결제만 대상 정보를 수정할 수 있습니다.");
        }

        throw new AccessDeniedException("결제 대상 정보 수정 권한이 없습니다.");
    }

    private void validateCommonTargetOwnership(Payment payment, Long requestedTargetId, Long principalUserId) {
        if (requestedTargetId == null) {
            throw new AccessDeniedException("결제 대상 정보가 필요합니다.");
        }

        String targetCode = payment.getPaymentTargetType() != null
                ? payment.getPaymentTargetType().getPaymentTargetCode()
                : null;
        if (targetCode == null) {
            throw new AccessDeniedException("지원하지 않는 결제 대상 타입입니다.");
        }

        switch (targetCode) {
            case "RESERVATION" -> validateReservationOwner(requestedTargetId, principalUserId);
            case "BANNER_APPLICATION" -> validateBannerApplicationOwner(requestedTargetId, principalUserId);
            case "BOOTH_APPLICATION" -> validateBoothApplicationOwner(requestedTargetId, principalUserId);
            case "BOOTH", "AD" -> throw new AccessDeniedException("해당 결제 대상은 외부 대상 정보 수정이 허용되지 않습니다.");
            default -> throw new AccessDeniedException("지원하지 않는 결제 대상 타입입니다.");
        }
    }

    private void validatePaymentTargetCreationPermission(PaymentTargetType paymentTargetType, Long requestedTargetId, Users user) {
        if (requestedTargetId == null) {
            return;
        }

        String roleCode = user.getRoleCode() != null ? user.getRoleCode().getCode() : null;
        if ("ADMIN".equals(roleCode)) {
            return;
        }

        String targetCode = paymentTargetType != null
                ? paymentTargetType.getPaymentTargetCode()
                : null;
        // 배너 신청자는 행사 관리자이므로 배너 신청만 아래의 본인 확인을 거쳐 허용한다.
        if ("EVENT_MANAGER".equals(roleCode) && !"BANNER_APPLICATION".equals(targetCode)) {
            throw new AccessDeniedException("행사 관리자는 결제 대상 정보를 직접 지정할 수 없습니다.");
        }

        if (targetCode == null) {
            throw new AccessDeniedException("지원하지 않는 결제 대상 타입입니다.");
        }
        Long principalUserId = user.getUserId();

        switch (targetCode) {
            case "RESERVATION" -> validateReservationOwner(requestedTargetId, principalUserId);
            case "BANNER_APPLICATION" -> validateBannerApplicationOwner(requestedTargetId, principalUserId);
            case "BOOTH_APPLICATION" -> validateBoothApplicationOwner(requestedTargetId, principalUserId);
            // BOOTH/AD 생성 경로에는 사용자 소유권을 증명할 매핑이 없어 외부 지정 targetId를 거부한다.
            case "BOOTH", "AD" -> throw new AccessDeniedException("해당 결제 대상은 생성 시 외부 대상 지정이 허용되지 않습니다.");
            default -> throw new AccessDeniedException("지원하지 않는 결제 대상 타입입니다.");
        }
    }

    private void validateReservationOwner(Long reservationId, Long principalUserId) {
        Reservation reservation = reservationRepository.findById(reservationId)
                .orElseThrow(() -> new AccessDeniedException("본인 예약만 결제 대상에 연결할 수 있습니다."));
        Long reservationUserId = reservation.getUser() != null ? reservation.getUser().getUserId() : null;
        if (!Objects.equals(reservationUserId, principalUserId)) {
            throw new AccessDeniedException("본인 예약만 결제 대상에 연결할 수 있습니다.");
        }
    }

    private void validateBannerApplicationOwner(Long bannerApplicationId, Long principalUserId) {
        BannerApplication bannerApplication = bannerApplicationRepository.findById(bannerApplicationId)
                .orElseThrow(() -> new AccessDeniedException("본인 배너 신청만 결제 대상에 연결할 수 있습니다."));
        Long applicantUserId = bannerApplication.getApplicantId() != null
                ? bannerApplication.getApplicantId().getUserId()
                : null;
        if (!Objects.equals(applicantUserId, principalUserId)) {
            throw new AccessDeniedException("본인 배너 신청만 결제 대상에 연결할 수 있습니다.");
        }
    }

    private void validateBoothApplicationOwner(Long boothApplicationId, Long principalUserId) {
        BoothApplication boothApplication = boothApplicationRepository.findById(boothApplicationId)
                .orElseThrow(() -> new AccessDeniedException("본인 부스 신청만 결제 대상에 연결할 수 있습니다."));
        Users boothUser = userRepository.findByEmail(boothApplication.getBoothEmail())
                .orElseThrow(() -> new AccessDeniedException("본인 부스 신청만 결제 대상에 연결할 수 있습니다."));
        if (!Objects.equals(boothUser.getUserId(), principalUserId)) {
            throw new AccessDeniedException("본인 부스 신청만 결제 대상에 연결할 수 있습니다.");
        }
    }

    private boolean isManagedBy(Event event, Long managerUserId) {
        return event != null
                && event.getManager() != null
                && Objects.equals(event.getManager().getUserId(), managerUserId);
    }

    /**
     * 결제 대상 타입별 고유 merchantUid 생성
     * 형식: {PREFIX}_yyyyMMddHHmm_xxxxx
     * 예: TICKET_202501080330_12345, BOOTH_202501080330_12345, AD_202501080330_12345
     */
    public String generateMerchantUid(String targetType) {
        // 결제 대상 타입별 접두사 설정
        String prefix;
        switch (targetType) {
            case "RESERVATION":
                prefix = "TICKET";
                break;
            case "BOOTH":
            case "BOOTH_APPLICATION":
                prefix = "BOOTH";
                break;
            case "BANNER_APPLICATION":
                prefix = "BANNER";
                break;
            case "AD":
                prefix = "AD";
                break;
            default:
                prefix = "PAY";
        }

        // 현재 시간을 yyyyMMddHHmm 형식으로 포맷
        String timestamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHHmm"));

        // 5자리 랜덤 숫자 생성 (10000~99999)
        Random random = new Random();
        int randomNum = 10000 + random.nextInt(90000);

        return String.format("%s_%s_%d", prefix, timestamp, randomNum);
    }

    /**
     * 결제 완료 후 후속 처리 로직
     * - 예약 상태 업데이트
     * - 티켓 발급
     * - 알림 전송 등
     */
    private PaymentCompletionNotification processPaymentCompletionActions(Payment payment) {
        return processPaymentCompletionActions(payment, null, null);
    }
    
    /**
     * 결제 완료 후 후속 처리 로직 (scheduleId, ticketId 전달)
     */
    private PaymentCompletionNotification processPaymentCompletionActions(Payment payment, Long scheduleId, Long ticketId) {
        String targetType = payment.getPaymentTargetType().getPaymentTargetCode();

        try {
            switch (targetType) {
                case "RESERVATION":
                    return processReservationPaymentCompletion(payment, scheduleId, ticketId);
                case "BOOTH":
                    processBoothPaymentCompletion(payment);
                    break;
                case "BOOTH_APPLICATION":
                    processBoothApplyPaymentCompletion(payment);
                    break;
                case "BANNER_APPLICATION":
                    processBannerPaymentCompletion(payment);
                    break;
                case "AD":
                    processAdvertisementPaymentCompletion(payment);
                    break;
                default:
                    // 알 수 없는 결제 타입에 대한 로그
                    System.out.println("알 수 없는 결제 타입: " + targetType);
            }
        } catch (Exception e) {
            System.err.println("결제 완료 후속 처리 실패 - paymentId: " + payment.getPaymentId() +
                    ", targetType: " + targetType + ", error: " + e.getMessage());
            if ("RESERVATION".equals(targetType)) {
                throw e;
            }
        }
        return null;
    }

    /**
     * 결제 완료 후 예매 생성 (scheduleId, ticketId 직접 전달)
     */
    private Long createReservationAfterPayment(Payment payment, Long scheduleId, Long ticketId) {
        try {
            System.out.println("결제 완료 후 예매 생성 시작 - paymentId: " + payment.getPaymentId());
            
            // 결제 정보에서 예매 생성에 필요한 정보 추출
            // 현재 Payment 엔티티에 scheduleId, ticketId 필드가 없으므로
            // 임시로 더미 데이터를 사용하고, 향후 개선이 필요
            
            Event event = payment.getEvent();
            Users user = payment.getUser();
            
            if (event == null) {
                throw new IllegalArgumentException("이벤트 정보가 없습니다.");
            }
            
            if (user == null) {
                throw new IllegalArgumentException("사용자 정보가 없습니다.");
            }
            

            EventSchedule schedule = eventScheduleRepository.findById(scheduleId)
                    .orElseThrow(() -> new IllegalArgumentException("존재하지 않는 스케줄 ID: " + scheduleId));
            Ticket ticket = ticketRepository.findById(ticketId)
                    .orElseThrow(() -> new IllegalArgumentException("존재하지 않는 티켓 ID: " + ticketId));
            
            // ReservationRequestDto 생성
            ReservationRequestDto reservationRequest = new ReservationRequestDto();
            reservationRequest.setEventId(event.getEventId());
            reservationRequest.setScheduleId(schedule.getScheduleId());
            reservationRequest.setTicketId(ticket.getTicketId());
            reservationRequest.setQuantity(payment.getQuantity());
            reservationRequest.setPrice(payment.getAmount().intValue());
            
            // ReservationService를 사용하여 예약 생성
            Reservation reservation = reservationService.createReservation(
                reservationRequest, 
                user.getUserId(), 
                payment.getPaymentId()
            );
            
            System.out.println("예매 생성 성공 - reservationId: " + reservation.getReservationId() +
                              ", ticketId: " + ticket.getTicketId() + ", quantity: " + payment.getQuantity());

            AttendeeFormSaveRequestDto attendeeFormSaveRequestDto = AttendeeFormSaveRequestDto.builder()
                .reservationId(reservation.getReservationId())
                .totalAllowed(reservation.getQuantity())
                .build();

            // 참석자 저장 및 참석자 링크 폼 생성
            AttendeeFormSaveResponseDto attendeeFormSaveResponseDto =
                attendeeFormAttendeeService.saveAttendeeFormAndAttendee(user.getUserId(), attendeeFormSaveRequestDto);

            System.out.println("참석자 생성 성공 - reservationId: " + reservation.getReservationId() +
                ", 폼 링크 (티켓 매수 1 이상 시: " + attendeeFormSaveResponseDto.getToken() + ", quantity: " + payment.getQuantity());

            return reservation.getReservationId();
            
        } catch (Exception e) {
            System.err.println("예매 생성 실패 - paymentId: " + payment.getPaymentId() +
                              ", error: " + e.getMessage());
            e.printStackTrace();
            throw new IllegalStateException("예매 생성에 실패했습니다: " + e.getMessage(), e);
        }
    }

    /**
     * 예약 결제 완료 처리
     * - 결제 완료 후 예약 생성 (방식 A)
     */
    private PaymentCompletionNotification processReservationPaymentCompletion(Payment payment) {
        return processReservationPaymentCompletion(payment, null, null);
    }
    
    /**
     * 예약 결제 완료 처리 (scheduleId, ticketId 전달)
     */
    private PaymentCompletionNotification processReservationPaymentCompletion(Payment payment, Long scheduleId, Long ticketId) {
        try {
            // 방식 A: 결제 완료 후 예매 생성 (targetId가 null인 경우만)
            if (payment.getTargetId() == null) {
                // targetId가 null이면 결제 후 예매 생성해야 하는 상황
                Long reservationId = createReservationAfterPayment(payment, scheduleId, ticketId);

                System.out.println("🔴 [PaymentService] 예매 생성 완료 - reservationId: " + reservationId);
                
                // payment의 targetId를 실제 예매 ID로 업데이트
                payment.setTargetId(reservationId);
                Payment savedPayment = paymentRepository.save(payment);
                
                System.out.println("🔴 [PaymentService] payment 업데이트 완료 - paymentId: " + savedPayment.getPaymentId() +
                        ", targetId: " + savedPayment.getTargetId());

                System.out.println("결제 후 예매 생성 완료 - paymentId: " + payment.getPaymentId() +
                        ", reservationId: " + reservationId);
                
                return new PaymentCompletionNotification(savedPayment.getPaymentId(), reservationId);
            } else {
                // targetId가 이미 있는 경우: 기존 예매에 대한 알림만 발송
                System.out.println("기존 예약에 대한 알림 발송 - paymentId: " + payment.getPaymentId() +
                        ", targetId: " + payment.getTargetId());
                return new PaymentCompletionNotification(payment.getPaymentId(), payment.getTargetId());
            }

        } catch (Exception e) {
            System.err.println("예약 처리 실패 - paymentId: " + payment.getPaymentId() +
                    ", error: " + e.getMessage());
            throw e; // 예외를 다시 던져서 결제 취소 등의 처리가 가능하도록 함
        }
    }

    /**
     * 부스 신청 결제 완료 처리
     */
    private void processBoothApplyPaymentCompletion(Payment payment) {
        try {
            if (payment.getTargetId() == null) {
                System.err.println("부스 결제 완료 처리 실패 - targetId가 null입니다. paymentId: " + payment.getPaymentId());
                return;
            }

            // targetId는 부스 ID가 아니라 부스 신청 ID
            BoothApplication boothApplication = boothApplicationRepository.findById(payment.getTargetId())
                    .orElseThrow(() -> new CustomException(HttpStatus.NOT_FOUND, "부스 신청 정보를 찾을 수 없습니다."));
            System.out.println("부스 결제 완료 처리됨 - targetId: " + payment.getTargetId() +
                    ", boothTitle: " + boothApplication.getBoothTitle());

            // 필요시 여기에 추가 로직 구현 (상태 업데이트, 알림 등)
            // 현재는 BoothPaymentController에서 처리하고 있으므로 로깅만 수행

        } catch (Exception e) {
            System.err.println("부스 결제 완료 처리 중 오류 발생 - paymentId: " + payment.getPaymentId() +
                    ", error: " + e.getMessage());
        }
    }

    /**
     * 부스 결제 완료 처리
     */
    private void processBoothPaymentCompletion(Payment payment) {
        try {
            Long boothId = payment.getTargetId();
            if (boothId == null) {
                System.err.println("부스 결제 완료 처리 실패 - targetId가 null입니다. paymentId: " + payment.getPaymentId());
                return;
            }

            // 부스 신청 정보 조회
            Booth booth = boothRepository.findById(boothId)
                    .orElseThrow(() -> new IllegalArgumentException("부스 신청 정보를 찾을 수 없습니다: " + boothId));;

            System.out.println("부스 결제 완료 처리됨 - targetId: " + payment.getTargetId() +
                    ", boothTitle: " + booth.getBoothTitle());

            // 필요시 여기에 추가 로직 구현 (상태 업데이트, 알림 등)
            // 현재는 BoothPaymentController에서 처리하고 있으므로 로깅만 수행

        } catch (Exception e) {
            System.err.println("부스 결제 완료 처리 중 오류 발생 - paymentId: " + payment.getPaymentId() +
                    ", error: " + e.getMessage());
        }
    }

    /**
     * 배너 결제 완료 처리
     */
    private void processBannerPaymentCompletion(Payment payment) {
        try {
            Long bannerApplicationId = payment.getTargetId();
            if (bannerApplicationId == null) {
                System.err.println("배너 결제 완료 처리 실패 - targetId가 null입니다. paymentId: " + payment.getPaymentId());
                return;
            }

            // 배너 신청 정보 조회
            BannerApplication application = bannerApplicationRepository.findById(bannerApplicationId)
                    .orElseThrow(() -> new IllegalArgumentException("배너 신청 정보를 찾을 수 없습니다: " + bannerApplicationId));

            System.out.println("배너 결제 완료 처리됨 - targetId: " + payment.getTargetId() +
                    ", title: " + application.getTitle());

            // 배너 슬롯 활성화 (향후 승인과 결제를 분리할 때를 대비한 로직)
            // 현재는 BannerPaymentController에서 결제 상태 업데이트만 처리하고 
            // 실제 슬롯 활성화는 markPaid에서 이미 처리됨

        } catch (Exception e) {
            System.err.println("배너 결제 완료 처리 중 오류 발생 - paymentId: " + payment.getPaymentId() +
                    ", error: " + e.getMessage());
        }
    }

    /**
     * 광고 결제 완료 처리
     */
    private void processAdvertisementPaymentCompletion(Payment payment) {
        // TODO: 광고 활성화 로직 구현
        System.out.println("광고 결제 완료 처리됨 - targetId: " + payment.getTargetId());
    }

    /**
     * 아임포트 API를 통한 결제 검증
     * PG사에서 실제로 결제가 완료되었는지 확인
     */
    private IamportPaymentInfo validatePaymentWithIamport(String impUid, Payment payment) {
        try {
            System.out.println("아임포트 결제 검증 시작 - impUid: " + impUid + ", 예상금액: " + payment.getAmount());

            IamportPaymentInfo paymentInfo = iamportPaymentVerifier.findPayment(impUid);
            validatePaymentWithIamportInfo(impUid, payment, paymentInfo);
            return paymentInfo;
        } catch (Exception e) {
            throw new IllegalStateException("아임포트 결제 검증 실패: " + e.getMessage(), e);
        }
    }

    private IamportPaymentInfo validatePaymentWithIamportSnapshot(String impUid, PaymentCompletionSnapshot payment) {
        try {
            System.out.println("아임포트 결제 검증 시작 - impUid: " + impUid + ", 예상금액: " + payment.amount());

            IamportPaymentInfo paymentInfo = iamportPaymentVerifier.findPayment(impUid);
            validatePaymentWithIamportSnapshotInfo(impUid, payment, paymentInfo);
            return paymentInfo;
        } catch (Exception e) {
            throw new IllegalStateException("아임포트 결제 검증 실패: " + e.getMessage(), e);
        }
    }

    private void validatePaymentWithIamportInfo(String impUid, Payment payment, IamportPaymentInfo paymentInfo) {
        if (!Objects.equals(impUid, paymentInfo.impUid())) {
            throw new IllegalStateException("아임포트 결제 ID가 일치하지 않습니다.");
        }
        if (!Objects.equals(payment.getMerchantUid(), paymentInfo.merchantUid())) {
            throw new IllegalStateException("아임포트 주문번호가 일치하지 않습니다.");
        }
        if (!"paid".equals(paymentInfo.status())) {
            throw new IllegalStateException("아임포트에서 결제가 완료되지 않았습니다. 상태: " + paymentInfo.status());
        }
        if (paymentInfo.amount() == null || paymentInfo.amount().compareTo(payment.getAmount()) != 0) {
            throw new IllegalStateException("아임포트 결제 금액이 일치하지 않습니다.");
        }
    }

    private void validatePaymentWithIamportSnapshotInfo(
            String impUid,
            PaymentCompletionSnapshot payment,
            IamportPaymentInfo paymentInfo
    ) {
        if (!Objects.equals(impUid, paymentInfo.impUid())) {
            throw new IllegalStateException("아임포트 결제 ID가 일치하지 않습니다.");
        }
        if (!Objects.equals(payment.merchantUid(), paymentInfo.merchantUid())) {
            throw new IllegalStateException("아임포트 주문번호가 일치하지 않습니다.");
        }
        if (!"paid".equals(paymentInfo.status())) {
            throw new IllegalStateException("아임포트에서 결제가 완료되지 않았습니다. 상태: " + paymentInfo.status());
        }
        if (paymentInfo.amount() == null || paymentInfo.amount().compareTo(payment.amount()) != 0) {
            throw new IllegalStateException("아임포트 결제 금액이 일치하지 않습니다.");
        }
    }

    private void validateReservationIntentUnchanged(
            ReservationPaymentIntent expected,
            ReservationPaymentIntent actual
    ) {
        if (!Objects.equals(expected, actual)) {
            throw new IllegalStateException("예약 결제 intent가 결제 검증 중 변경되었습니다.");
        }
    }

    private ReservationPaymentIntent validateReservationPaymentIntentRequest(
            PaymentRequestDto paymentRequestDto,
            PaymentTargetType paymentTargetType,
            Event event,
            Long userId,
            String merchantUid
    ) {
        String targetType = paymentTargetType != null
                ? paymentTargetType.getPaymentTargetCode()
                : null;
        if (!"RESERVATION".equals(targetType)) {
            return null;
        }
        if (event == null || event.getEventId() == null) {
            throw new IllegalArgumentException("예약 결제 요청에는 eventId가 필요합니다.");
        }
        if (paymentRequestDto.getScheduleId() == null || paymentRequestDto.getTicketId() == null) {
            throw new IllegalArgumentException("예약 결제 요청에는 scheduleId와 ticketId가 필요합니다.");
        }

        ScheduleTicket scheduleTicket = validateReservationScheduleTicket(
                event,
                paymentRequestDto.getScheduleId(),
                paymentRequestDto.getTicketId());
        Ticket ticket = scheduleTicket.getTicket();
        validateTicketMaxPurchase(ticket, paymentRequestDto.getQuantity());

        BigDecimal unitPrice = BigDecimal.valueOf(ticket.getPrice());
        BigDecimal expectedAmount = unitPrice.multiply(BigDecimal.valueOf(paymentRequestDto.getQuantity()));
        if (paymentRequestDto.getPrice().compareTo(unitPrice) != 0) {
            throw new IllegalArgumentException("티켓 가격과 결제 요청 가격이 일치하지 않습니다.");
        }
        if (paymentRequestDto.getAmount() != null && paymentRequestDto.getAmount().compareTo(expectedAmount) != 0) {
            throw new IllegalArgumentException("티켓 가격과 결제 요청 총액이 일치하지 않습니다.");
        }

        return new ReservationPaymentIntent(
                event.getEventId(),
                paymentRequestDto.getScheduleId(),
                paymentRequestDto.getTicketId(),
                paymentRequestDto.getQuantity(),
                expectedAmount,
                targetType,
                userId,
                merchantUid);
    }

    private ReservationPaymentIntent validateReservationCompletionRequest(
            Payment payment,
            PaymentRequestDto paymentRequestDto,
            CustomUserDetails userDetails
    ) {
        String targetType = payment.getPaymentTargetType() != null
                ? payment.getPaymentTargetType().getPaymentTargetCode()
                : null;
        if (!"RESERVATION".equals(targetType)) {
            return null;
        }
        if (paymentRequestDto.getScheduleId() == null || paymentRequestDto.getTicketId() == null) {
            throw new IllegalArgumentException("예약 결제 완료에는 scheduleId와 ticketId가 필요합니다.");
        }
        Event event = payment.getEvent();
        if (event == null || event.getEventId() == null) {
            throw new IllegalArgumentException("예약 결제에 이벤트 정보가 없습니다.");
        }
        Long paymentUserId = payment.getUser() != null ? payment.getUser().getUserId() : null;
        Long principalUserId = userDetails != null ? userDetails.getUserId() : null;
        ReservationPaymentIntent intent = reservationPaymentIntentStore
                .find(payment.getMerchantUid(), paymentUserId)
                .orElseThrow(() -> new IllegalArgumentException("예약 결제 intent가 없습니다."));
        if (!Objects.equals(intent.userId(), paymentUserId)
                || !Objects.equals(intent.userId(), principalUserId)
                || !Objects.equals(intent.merchantUid(), payment.getMerchantUid())
                || !"RESERVATION".equals(intent.targetType())) {
            throw new AccessDeniedException("예약 결제 intent가 결제 정보와 일치하지 않습니다.");
        }
        if (!Objects.equals(intent.eventId(), event.getEventId())
                || !Objects.equals(intent.scheduleId(), paymentRequestDto.getScheduleId())
                || !Objects.equals(intent.ticketId(), paymentRequestDto.getTicketId())) {
            throw new IllegalArgumentException("예약 결제 intent와 완료 요청이 일치하지 않습니다.");
        }
        if (!Objects.equals(intent.quantity(), payment.getQuantity())
                || intent.amount().compareTo(payment.getAmount()) != 0) {
            throw new IllegalArgumentException("예약 결제 intent와 결제 금액 또는 수량이 일치하지 않습니다.");
        }
        if (paymentRequestDto.getQuantity() != null && !Objects.equals(paymentRequestDto.getQuantity(), intent.quantity())) {
            throw new IllegalArgumentException("예약 결제 intent와 완료 요청 수량이 일치하지 않습니다.");
        }
        if (paymentRequestDto.getAmount() != null && paymentRequestDto.getAmount().compareTo(intent.amount()) != 0) {
            throw new IllegalArgumentException("예약 결제 intent와 완료 요청 금액이 일치하지 않습니다.");
        }
        if (paymentRequestDto.getPrice() != null && paymentRequestDto.getPrice().compareTo(unitPriceFrom(intent)) != 0) {
            throw new IllegalArgumentException("예약 결제 intent와 완료 요청 가격이 일치하지 않습니다.");
        }

        ScheduleTicket scheduleTicket = validateReservationScheduleTicket(event, intent.scheduleId(), intent.ticketId());
        validateTicketMaxPurchase(scheduleTicket.getTicket(), intent.quantity());
        BigDecimal expectedAmount = BigDecimal.valueOf(scheduleTicket.getTicket().getPrice())
                .multiply(BigDecimal.valueOf(intent.quantity()));
        if (expectedAmount.compareTo(intent.amount()) != 0) {
            throw new IllegalArgumentException("티켓 가격과 결제 금액이 일치하지 않습니다.");
        }

        return intent;
    }

    private ScheduleTicket validateReservationScheduleTicket(Event event, Long scheduleId, Long ticketId) {
        EventSchedule schedule = eventScheduleRepository.findById(scheduleId)
                .orElseThrow(() -> new IllegalArgumentException("존재하지 않는 스케줄 ID: " + scheduleId));
        Long scheduleEventId = schedule.getEvent() != null ? schedule.getEvent().getEventId() : null;
        if (!Objects.equals(scheduleEventId, event.getEventId())) {
            throw new IllegalArgumentException("스케줄이 결제 이벤트에 속하지 않습니다.");
        }

        ScheduleTicket scheduleTicket = scheduleTicketRepository.findById(new ScheduleTicketId(ticketId, scheduleId))
                .orElseThrow(() -> new IllegalArgumentException("스케줄에 등록된 티켓이 아닙니다."));
        Ticket ticket = scheduleTicket.getTicket();
        if (ticket == null || ticket.getPrice() == null) {
            throw new IllegalArgumentException("티켓 가격 정보가 없습니다.");
        }
        return scheduleTicket;
    }

    private void validateTicketMaxPurchase(Ticket ticket, Integer quantity) {
        if (ticket.getMaxPurchase() != null && quantity != null && quantity > ticket.getMaxPurchase()) {
            throw new IllegalArgumentException("티켓 최대 구매 수량을 초과했습니다.");
        }
    }

    private BigDecimal unitPriceFrom(ReservationPaymentIntent intent) {
        try {
            return intent.amount().divide(BigDecimal.valueOf(intent.quantity()), RoundingMode.UNNECESSARY);
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException("예약 결제 intent 금액은 수량으로 정확히 나누어져야 합니다.", e);
        }
    }

    /**
     * 결제 금액 유효성 검증
     */
    private void validatePaymentAmount(BigDecimal amount) {
        if (amount == null || amount.compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException("결제 금액이 유효하지 않습니다: " + amount);
        }

        // 최대 결제 금액 제한 (배너 광고 고려하여 1억원으로 상향 조정)
        BigDecimal maxAmount = new BigDecimal("100000000");
        if (amount.compareTo(maxAmount) > 0) {
            throw new IllegalArgumentException("결제 금액이 최대 한도를 초과했습니다 (최대 1억원): " + amount);
        }
    }

    /**
     * 결제 요청 데이터 유효성 검증
     */
    private void validatePaymentRequest(PaymentRequestDto paymentRequestDto) {
        if (paymentRequestDto == null) {
            throw new IllegalArgumentException("결제 요청 데이터가 없습니다.");
        }

        if (paymentRequestDto.getPrice() == null) {
            throw new IllegalArgumentException("결제 금액이 없습니다.");
        }

        validatePaymentAmount(paymentRequestDto.getPrice());

        if (paymentRequestDto.getQuantity() == null || paymentRequestDto.getQuantity() <= 0) {
            throw new IllegalArgumentException("수량이 유효하지 않습니다: " + paymentRequestDto.getQuantity());
        }

        if (paymentRequestDto.getPaymentTargetType() == null || paymentRequestDto.getPaymentTargetType().trim().isEmpty()) {
            throw new IllegalArgumentException("결제 대상 타입이 없습니다.");
        }
    }

    /**
     * 결제 완료 알림 발송 (웹 + HTML 이메일 동시)
     */
    public void sendPaymentCompletionNotifications(Payment payment, Long reservationId) {
        Long userId = payment.getUser().getUserId();
        String eventTitle = payment.getEvent() != null ? payment.getEvent().getTitleKr() : "이벤트";
        BigDecimal amount = payment.getAmount();

        // 무료 티켓 여부 확인
        boolean isFreeTicket = amount.compareTo(BigDecimal.ZERO) == 0;
        String actionType = isFreeTicket ? "예매" : "결제";

        try {
            // 1. 웹 알림 발송 (실시간)
            NotificationRequestDto webNotification = NotificationService.buildWebNotification(
                    userId,
                    isFreeTicket ? "RESERVATION" : "PAYMENT",
                    String.format("%s 완료", actionType),
                    String.format("%s %s가 완료되었습니다! 마이페이지에서 확인해보세요.", eventTitle, actionType),
                    "/mypage/reservation"
            );
            notificationService.createNotification(webNotification);
        } catch (Exception e) {
            System.err.println("결제 완료 웹 알림 발송 실패 - paymentId: " + payment.getPaymentId() +
                    ", error: " + e.getMessage());
        }
        try {
            // 2. HTML 템플릿 이메일 발송 (새로운 전용 서비스 사용)
            paymentCompletionEmailService.sendPaymentCompletionEmail(payment, reservationId);
        } catch (Exception e) {
            System.err.println("결제 완료 이메일 발송 실패 - paymentId: " + payment.getPaymentId() +
                    ", error: " + e.getMessage());
        }
        System.out.println(String.format("결제 완료 알림 처리 완료 - userId: %d, paymentId: %d, type: %s",
                userId, payment.getPaymentId(), actionType));
    }

    private void dispatchPaymentCompletionNotification(PaymentCompletionNotification notification) {
        try {
            Payment payment = paymentRepository.findByIdForCompletionNotification(notification.paymentId())
                    .orElseThrow(() -> new IllegalStateException("결제 완료 알림 대상 결제를 찾을 수 없습니다: " + notification.paymentId()));
            sendPaymentCompletionNotifications(payment, notification.reservationId());
        } catch (Exception e) {
            System.err.println("결제 완료 알림 예약 실패 - paymentId: " + notification.paymentId() +
                    ", error: " + e.getMessage());
        }
    }

    /**
     * 결제/예매 완료 이메일 내용 생성
     */
    private String generatePaymentEmailContent(Payment payment, Long reservationId, boolean isFreeTicket) {
        String userName = payment.getUser().getName();
        String eventTitle = payment.getEvent() != null ? payment.getEvent().getTitleKr() : "이벤트";
        String actionType = isFreeTicket ? "예매" : "결제";
        String amountText = isFreeTicket ? "무료" : payment.getAmount().toString() + "원";

        return String.format("""
                        안녕하세요, %s님
                        
                        %s %s가 성공적으로 완료되었습니다.
                        
                        [%s 정보]
                        - 이벤트: %s
                        - %s 금액: %s
                        - %s 일시: %s
                        - 예약 번호: %s
                        - 주문 번호: %s
                        
                        티켓 정보 및 QR 코드는 마이페이지 > 예매 내역에서 확인하실 수 있습니다.
                        
                        행사 당일 QR 코드 또는 예약 번호를 지참해 주시기 바랍니다.
                        
                        문의사항이 있으시면 언제든 고객센터로 연락 주세요.
                        
                        감사합니다.
                        FairPlay 팀
                        """,
                userName,
                eventTitle, actionType,
                actionType,
                eventTitle,
                actionType, amountText,
                actionType, payment.getPaidAt() != null ?
                        payment.getPaidAt().format(DateTimeFormatter.ofPattern("yyyy년 MM월 dd일 HH:mm")) :
                        LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy년 MM월 dd일 HH:mm")),
                reservationId != null ? reservationId.toString() : "처리중",
                payment.getMerchantUid()
        );
    }

    private record PaymentCompletionSnapshot(
            String merchantUid,
            BigDecimal amount,
            ReservationPaymentIntent reservationIntent
    ) {
        private static PaymentCompletionSnapshot from(Payment payment, ReservationPaymentIntent reservationIntent) {
            return new PaymentCompletionSnapshot(payment.getMerchantUid(), payment.getAmount(), reservationIntent);
        }
    }

    // 이메일에서 부스 결제 요청 처리 (인증 없이)
    @Transactional
    public PaymentResponseDto savePaymentFromEmail(PaymentRequestDto paymentRequestDto) {
        // 1. 요청 데이터 유효성 검증
        validatePaymentRequest(paymentRequestDto);

        // 2. 결제 타입에 따라 사용자 정보 가져오기
        if (!"BOOTH_APPLICATION".equals(paymentRequestDto.getPaymentTargetType()) && 
            !"BANNER_APPLICATION".equals(paymentRequestDto.getPaymentTargetType())) {
            throw new IllegalArgumentException("이메일 결제는 부스 또는 배너 신청에만 사용 가능합니다.");
        }

        if (paymentRequestDto.getTargetId() == null) {
            throw new IllegalArgumentException("신청 ID가 필요합니다.");
        }

        Users user;
        
        if ("BOOTH_APPLICATION".equals(paymentRequestDto.getPaymentTargetType())) {
            // 3-A. 부스 신청 정보에서 부스 이메일로 사용자 찾기
            BoothApplication boothApplication = boothApplicationRepository.findById(paymentRequestDto.getTargetId())
                    .orElseThrow(() -> new IllegalArgumentException("부스 신청 정보를 찾을 수 없습니다."));

            user = userRepository.findByEmail(boothApplication.getBoothEmail())
                    .orElseThrow(() -> new IllegalArgumentException("부스 관리자 계정을 찾을 수 없습니다: " + boothApplication.getBoothEmail()));

            // 4-A. 이벤트 정보 설정 (부스 신청에서 가져오기)
            paymentRequestDto.setEventId(boothApplication.getEvent().getEventId());
        } else {
            // 3-B. 배너 신청 정보에서 신청자 ID로 사용자 찾기
            BannerApplication bannerApplication = bannerApplicationRepository.findById(paymentRequestDto.getTargetId())
                    .orElseThrow(() -> new IllegalArgumentException("배너 신청 정보를 찾을 수 없습니다."));

            user = userRepository.findById(bannerApplication.getApplicantId().getUserId())
                    .orElseThrow(() -> new IllegalArgumentException("배너 신청자 계정을 찾을 수 없습니다: " + bannerApplication.getApplicantId()));

            // 4-B. 이벤트 정보 설정 (배너 신청에서 가져오기)
            paymentRequestDto.setEventId(bannerApplication.getEvent().getEventId());
        }

        // 5. 기존 savePayment 메서드 활용
        return savePayment(paymentRequestDto, user.getUserId());
    }

}
