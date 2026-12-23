package com.fairing.fairplay.file.service;

import com.fairing.fairplay.booth.repository.BoothRepository;
import com.fairing.fairplay.common.exception.CustomException;
import com.fairing.fairplay.core.security.CustomUserDetails;
import com.fairing.fairplay.core.service.LocalFileService;
import com.fairing.fairplay.event.repository.EventRepository;
import com.fairing.fairplay.file.dto.S3UploadRequestDto;
import com.fairing.fairplay.file.entity.File;
import com.fairing.fairplay.file.entity.FileLink;
import com.fairing.fairplay.file.repository.FileLinkRepository;
import com.fairing.fairplay.file.repository.FileRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.access.AccessDeniedException;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class FileServiceTest {

    private static final String TEMP_KEY = "private/tmp/2026-12-23/abc-123.png";

    private final FileRepository fileRepository = mock(FileRepository.class);
    private final FileLinkRepository fileLinkRepository = mock(FileLinkRepository.class);
    private final EventRepository eventRepository = mock(EventRepository.class);
    private final BoothRepository boothRepository = mock(BoothRepository.class);
    private final LocalFileService localFileService = mock(LocalFileService.class);
    private final FileService fileService = new FileService(
            fileRepository, fileLinkRepository, eventRepository, boothRepository, localFileService);

    private final File file = File.builder().id(1L).fileUrl("uploads/events/1/a.png").build();

    @BeforeEach
    void setUp() {
        when(fileRepository.findById(1L)).thenReturn(Optional.of(file));
        when(eventRepository.findManagerUserIdByEventId(10L)).thenReturn(Optional.of(100L));
        when(boothRepository.findBoothAdminUserIdById(20L)).thenReturn(200L);
    }

    @Test
    void strangerCannotDeleteLinkedOrUnlinkedFile() {
        linked("EVENT", 10L);
        assertDeleteRefused(user(999L, "EVENT_MANAGER"));
        linked("BOOTH", 20L);
        assertDeleteRefused(user(999L, "COMMON"));
        linked("USER", 300L);
        assertDeleteRefused(user(999L, "COMMON"));
        when(fileLinkRepository.findByFileId(1L)).thenReturn(List.of());
        assertDeleteRefused(user(999L, "COMMON"));
        assertDeleteRefused(null);

        verify(fileRepository, never()).delete(any());
        verifyNoInteractions(localFileService);
    }

    @Test
    void ownersAndAdminCanDelete() {
        linked("EVENT", 10L);
        fileService.deleteFile(1L, user(100L, "EVENT_MANAGER"));
        linked("BOOTH", 20L);
        fileService.deleteFile(1L, user(200L, "BOOTH_MANAGER"));
        linked("USER", 300L);
        fileService.deleteFile(1L, user(300L, "COMMON"));
        when(fileLinkRepository.findByFileId(1L)).thenReturn(List.of());
        fileService.deleteFile(1L, user(1L, "ADMIN"));

        verify(fileRepository, org.mockito.Mockito.times(4)).delete(file);
    }

    @Test
    void eventUpdateCannotDeleteAnotherEventsFile() {
        linked("EVENT", 11L);
        assertThatThrownBy(() -> fileService.deleteFileOfTarget(1L, "EVENT", 10L))
                .isInstanceOf(AccessDeniedException.class);

        linked("EVENT", 10L);
        fileService.deleteFileOfTarget(1L, "EVENT", 10L);
        verify(fileRepository).delete(file);
    }

    @Test
    void uploadRefusesPermanentAndTraversalKeys() {
        for (String key : new String[]{
                "uploads/events/1/banner.png",
                "private/tmp/../../uploads/events/1/banner.png",
                "private/tmp/2026-12-23/old.svg",
                null}) {
            assertThatThrownBy(() -> fileService.uploadFile(request(key))).isInstanceOf(CustomException.class);
        }

        verifyNoInteractions(localFileService);
    }

    @Test
    void uploadMovesTempKeyAndRecordsUploader() {
        when(localFileService.moveToPermanent(TEMP_KEY, "event-apply/banner"))
                .thenReturn("uploads/event-apply/banner/x.png");
        when(fileRepository.save(any(File.class))).thenAnswer(invocation -> invocation.getArgument(0));

        File saved = fileService.uploadOwnedFile(request(TEMP_KEY), 300L);

        assertThat(saved.getFileUrl()).isEqualTo("uploads/event-apply/banner/x.png");
        ArgumentCaptor<FileLink> link = ArgumentCaptor.forClass(FileLink.class);
        verify(fileLinkRepository).save(link.capture());
        assertThat(link.getValue().getTargetType()).isEqualTo("USER");
        assertThat(link.getValue().getTargetId()).isEqualTo(300L);
        verify(localFileService).moveToPermanent(anyString(), anyString());
    }

    private void assertDeleteRefused(CustomUserDetails userDetails) {
        assertThatThrownBy(() -> fileService.deleteFile(1L, userDetails)).isInstanceOf(AccessDeniedException.class);
    }

    private void linked(String targetType, Long targetId) {
        when(fileLinkRepository.findByFileId(1L)).thenReturn(List.of(
                FileLink.builder().file(file).targetType(targetType).targetId(targetId).build()));
    }

    private CustomUserDetails user(Long userId, String role) {
        return new CustomUserDetails(userId, userId + "@example.test", role, 1);
    }

    private S3UploadRequestDto request(String key) {
        return S3UploadRequestDto.builder().s3Key(key).originalFileName("a.png").fileType("image/png")
                .fileSize(1L).directoryPrefix("event-apply/banner").usage("banner").build();
    }
}
