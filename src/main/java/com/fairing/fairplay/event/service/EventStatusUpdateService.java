package com.fairing.fairplay.event.service;

import com.fairing.fairplay.common.exception.CustomException;
import com.fairing.fairplay.event.entity.Event;
import com.fairing.fairplay.event.entity.EventStatusCode;
import com.fairing.fairplay.event.repository.EventRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 이벤트 상태 배치의 단일 이벤트 처리를 담당하는 서비스
 * 스케줄러가 자기 메서드를 직접 호출하면 프록시를 거치지 않아 트랜잭션이 열리지 않으므로 별도 빈으로 분리
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EventStatusUpdateService {

    // 시스템 자동 변경인 경우 사용할 관리자 ID (예: -1L 또는 0L)
    private static final Long SYSTEM_MANAGER_ID = -1L;

    private final EventRepository eventRepository;
    private final EventVersionService eventVersionService;

    /**
     * 단일 이벤트의 상태를 업데이트 (독립적인 트랜잭션)
     */
    @Transactional(timeout = 10)
    public void updateEventStatus(Long eventId, EventStatusCode newStatus) {
        // 스케줄러가 조회한 Event는 준영속 상태라 변경이 저장되지 않으므로 트랜잭션 안에서 다시 조회
        Event event = eventRepository.findById(eventId)
                .orElseThrow(() -> new CustomException(HttpStatus.NOT_FOUND, "행사를 찾을 수 없습니다."));

        String oldStatusCode = event.getStatusCode().getCode();
        event.setStatusCode(newStatus);

        // 상태 변경 후 버전 생성
        eventVersionService.createEventVersion(event, SYSTEM_MANAGER_ID);

        log.info("eventId={} 상태 변경: {} → {}",
                eventId,
                oldStatusCode,
                newStatus.getCode());
    }
}
