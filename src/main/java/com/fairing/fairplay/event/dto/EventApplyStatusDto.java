package com.fairing.fairplay.event.dto;

import com.fairing.fairplay.event.entity.EventApply;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 비로그인 신청 상태 조회용. 담당자·사업자 정보와 첨부 파일 주소는 담지 않는다.
 */
public record EventApplyStatusDto(
        String statusCode,
        String statusName,
        String titleKr,
        String titleEng,
        String locationName,
        String mainCategoryName,
        String subCategoryName,
        LocalDate startDate,
        LocalDate endDate,
        LocalDateTime applyAt,
        LocalDateTime statusUpdatedAt
) {
    public static EventApplyStatusDto from(EventApply eventApply) {
        return new EventApplyStatusDto(
                eventApply.getStatusCode().getCode(),
                eventApply.getStatusCode().getName(),
                eventApply.getTitleKr(),
                eventApply.getTitleEng(),
                eventApply.getLocation() != null ? eventApply.getLocation().getPlaceName() : null,
                eventApply.getMainCategory() != null ? eventApply.getMainCategory().getGroupName() : null,
                eventApply.getSubCategory() != null ? eventApply.getSubCategory().getCategoryName() : null,
                eventApply.getStartDate(),
                eventApply.getEndDate(),
                eventApply.getApplyAt(),
                eventApply.getStatusUpdatedAt()
        );
    }
}
