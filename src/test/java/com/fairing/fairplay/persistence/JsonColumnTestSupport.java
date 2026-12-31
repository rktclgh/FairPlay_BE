package com.fairing.fairplay.persistence;

import com.fairing.fairplay.creator.dto.CreatorRequestDto;
import com.fairing.fairplay.creator.service.CreatorService;
import com.fairing.fairplay.event.dto.EventDetailModificationDto;
import com.fairing.fairplay.event.entity.Event;
import com.fairing.fairplay.event.entity.EventDetailModificationRequest;
import com.fairing.fairplay.event.entity.EventStatusCode;
import com.fairing.fairplay.event.entity.UpdateStatusCode;
import com.fairing.fairplay.ticket.dto.TicketSnapshotDto;
import com.fairing.fairplay.ticket.entity.Ticket;
import com.fairing.fairplay.ticket.entity.TicketVersion;
import com.fairing.fairplay.ticket.entity.TypesEnum;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 문자열 필드를 json 컬럼에 저장하고 다시 읽는 회귀 테스트.
 * 저장과 조회를 다른 트랜잭션에서 실행해 영속성 컨텍스트가 아니라 DB에서 값을 읽는다.
 */
abstract class JsonColumnTestSupport {

    @Autowired
    private CreatorService creatorService;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Test
    void modificationRequestKeepsOriginalAndModifiedData() {
        EventDetailModificationDto original = new EventDetailModificationDto();
        original.setTitleKr("원래 \"행사\"");
        original.setStartDate(LocalDate.of(2026, 1, 10));
        EventDetailModificationDto modified = new EventDetailModificationDto();
        modified.setTitleKr("바뀐 행사");
        modified.setStartDate(LocalDate.of(2026, 1, 20));

        Long requestId = transactionTemplate.execute(status -> {
            EventDetailModificationRequest request = new EventDetailModificationRequest();
            request.setEvent(persistEvent());
            request.setStatus(persistPendingStatus());
            request.setRequestedBy(1L);
            request.setOriginalDataFromDto(original);
            request.setModifiedDataFromDto(modified);
            entityManager.persist(request);
            return request.getRequestId();
        });

        EventDetailModificationRequest found = transactionTemplate.execute(status ->
                entityManager.find(EventDetailModificationRequest.class, requestId));
        assertThat(found.getOriginalDataAsDto()).usingRecursiveComparison().isEqualTo(original);
        assertThat(found.getModifiedDataAsDto()).usingRecursiveComparison().isEqualTo(modified);
    }

    @Test
    void ticketVersionKeepsSnapshot() {
        Ticket ticket = Ticket.builder()
                .name("일반권")
                .price(10000)
                .stock(100)
                .visible(true)
                .deleted(false)
                .types(TypesEnum.EVENT)
                .build();
        TicketSnapshotDto snapshot = new TicketSnapshotDto(ticket);

        Long versionId = transactionTemplate.execute(status -> {
            entityManager.persist(ticket);
            TicketVersion version = new TicketVersion();
            version.setTicket(ticket);
            version.setVersionNumber(1);
            version.setUpdatedBy(1L);
            version.setSnapshotFromDto(snapshot);
            entityManager.persist(version);
            return version.getTicketVersionId();
        });

        TicketVersion found = transactionTemplate.execute(status ->
                entityManager.find(TicketVersion.class, versionId));
        assertThat(found.getSnapshotAsDto()).isEqualTo(snapshot);
    }

    @Test
    void creatorKeepsResponsibilities() {
        List<String> responsibilities = List.of("백엔드 개발", "\"인프라\" 운영");

        Long creatorId = creatorService.createCreator(creatorRequest(responsibilities)).getId();

        assertThat(creatorService.getCreatorById(creatorId).getResponsibilities())
                .containsExactlyElementsOf(responsibilities);
    }

    @Test
    void creatorCanBeSavedWithoutResponsibilities() {
        Long creatorId = creatorService.createCreator(creatorRequest(List.of())).getId();

        assertThat(creatorService.getCreatorById(creatorId).getResponsibilities()).isEmpty();
    }

    private CreatorRequestDto creatorRequest(List<String> responsibilities) {
        return CreatorRequestDto.builder()
                .name("제작자")
                .email("creator@example.com")
                .role("Backend")
                .responsibilities(responsibilities)
                .build();
    }

    private Event persistEvent() {
        EventStatusCode upcoming = new EventStatusCode();
        upcoming.setCode("UPCOMING");
        upcoming.setName("진행 예정");
        entityManager.persist(upcoming);

        Event event = new Event();
        event.setStatusCode(upcoming);
        event.setEventCode("JSON-COLUMN-TEST");
        event.setTitleKr("행사");
        event.setTitleEng("Event");
        entityManager.persist(event);
        return event;
    }

    private UpdateStatusCode persistPendingStatus() {
        UpdateStatusCode pending = new UpdateStatusCode();
        pending.setCode("PENDING");
        pending.setName("대기");
        entityManager.persist(pending);
        return pending;
    }
}
