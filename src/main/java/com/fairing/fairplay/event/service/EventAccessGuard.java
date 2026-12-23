package com.fairing.fairplay.event.service;

import com.fairing.fairplay.common.exception.CustomException;
import com.fairing.fairplay.core.security.CustomUserDetails;
import com.fairing.fairplay.event.repository.EventRepository;
import com.fairing.fairplay.file.entity.File;
import com.fairing.fairplay.file.repository.FileRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 행사 단위 소유권 검사. {@code @FunctionAuth}는 동작하지 않으므로 컨트롤러에서 직접 호출한다.
 */
@Component
@RequiredArgsConstructor
public class EventAccessGuard {

    private static final String ROLE_ADMIN = "ADMIN";

    private final EventRepository eventRepository;
    private final FileRepository fileRepository;

    /** 전체 관리자 또는 해당 행사의 담당자만 통과 */
    public void requireAdminOrEventManager(Long eventId, CustomUserDetails user) {
        requireLogin(user);
        if (ROLE_ADMIN.equals(user.getRoleCode())) {
            return;
        }
        Long managerId = eventRepository.findManagerUserIdByEventId(eventId)
                .orElseThrow(() -> new CustomException(HttpStatus.NOT_FOUND, "해당 행사를 찾을 수 없습니다."));
        if (!managerId.equals(user.getUserId())) {
            throw new CustomException(HttpStatus.FORBIDDEN, "해당 행사에 대한 권한이 없습니다.");
        }
    }

    /** 전체 관리자 또는 본인만 통과 */
    public void requireAdminOrSelf(Long userId, CustomUserDetails user) {
        requireLogin(user);
        if (!ROLE_ADMIN.equals(user.getRoleCode()) && !user.getUserId().equals(userId)) {
            throw new CustomException(HttpStatus.FORBIDDEN, "접근 권한이 없습니다.");
        }
    }

    /** 삭제 요청된 파일이 모두 해당 대상(EVENT, BOOTH 등)에 연결된 파일인지 확인 */
    public void requireFilesLinkedTo(List<Long> fileIds, String targetType, Long targetId) {
        if (fileIds == null || fileIds.isEmpty()) {
            return;
        }
        Set<Long> linkedFileIds = fileRepository.findByTargetTypeAndTargetId(targetType, targetId).stream()
                .map(File::getId)
                .collect(Collectors.toSet());
        if (!linkedFileIds.containsAll(fileIds)) {
            throw new CustomException(HttpStatus.FORBIDDEN, "해당 대상에 속하지 않은 파일은 삭제할 수 없습니다.");
        }
    }

    private void requireLogin(CustomUserDetails user) {
        if (user == null) {
            throw new CustomException(HttpStatus.UNAUTHORIZED, "로그인이 필요합니다.");
        }
    }
}
