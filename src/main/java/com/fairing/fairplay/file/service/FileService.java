package com.fairing.fairplay.file.service;

import com.fairing.fairplay.common.exception.CustomException;
import com.fairing.fairplay.core.service.AwsS3Service;
import com.fairing.fairplay.core.service.LocalFileService;
import com.fairing.fairplay.core.security.CustomUserDetails;
import com.fairing.fairplay.core.util.TempUploadKeyPolicy;
import com.fairing.fairplay.core.util.UploadFilePolicy;
import com.fairing.fairplay.booth.repository.BoothRepository;
import com.fairing.fairplay.event.repository.EventRepository;
import com.fairing.fairplay.file.dto.S3UploadRequestDto;
import com.fairing.fairplay.file.entity.File;
import com.fairing.fairplay.file.entity.FileLink;
import com.fairing.fairplay.file.repository.FileLinkRepository;
import com.fairing.fairplay.file.repository.FileRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
@Slf4j
public class FileService {

    public static final String TARGET_USER = "USER";
    private static final String TARGET_EVENT = "EVENT";
    private static final String TARGET_BOOTH = "BOOTH";

    private final FileRepository fileRepository;
    private final FileLinkRepository fileLinkRepository;
    private final EventRepository eventRepository;
    private final BoothRepository boothRepository;
    // S3 서비스 (주석처리 - 롤백 가능)
    // private final AwsS3Service awsS3Service;
    
    // 로컬 파일 서비스
    private final LocalFileService localFileService;

    @Transactional
    public File uploadFile(S3UploadRequestDto requestDto) {
        if (!TempUploadKeyPolicy.isMovableTempKey(requestDto.getS3Key())
                || !UploadFilePolicy.isAllowedExtension(requestDto.getS3Key())) {
            throw new CustomException(HttpStatus.BAD_REQUEST, "임시 업로드된 파일만 사용할 수 있습니다.");
        }

        String directory = requestDto.getDirectoryPrefix();
        // S3 파일 이동 (주석처리)
        // String newKey = awsS3Service.moveToPermanent(requestDto.getS3Key(), directory);
        
        // 로컬 파일 이동
        String newKey = localFileService.moveToPermanent(requestDto.getS3Key(), directory);
        log.info("FileService: Uploaded file to newKey: {}", newKey);

        File file = File.builder()
                .fileUrl(newKey)
                .referenced(true)
                .fileType(requestDto.getFileType())
                .directory(directory)
                .originalFileName(requestDto.getOriginalFileName())
                .storedFileName(extractFileName(newKey))
                .fileSize(requestDto.getFileSize())
                .thumbnail(requestDto.getUsage() != null && requestDto.getUsage().equalsIgnoreCase("thumbnail"))
                .build();

        return fileRepository.save(file);
    }

    @Transactional
    public void createFileLink(File file, String targetType, Long targetId) {
        FileLink fileLink = FileLink.builder()
                .file(file)
                .targetType(targetType)
                .targetId(targetId)
                .build();
        fileLinkRepository.save(fileLink);
        log.info("FileLink created: fileId={}, targetType={}, targetId={}", file.getId(), targetType, targetId);
    }

    // 파일 API로 직접 올린 파일은 올린 사용자를 소유자로 남긴다.
    @Transactional
    public File uploadOwnedFile(S3UploadRequestDto requestDto, Long userId) {
        File file = uploadFile(requestDto);
        createFileLink(file, TARGET_USER, userId);
        return file;
    }

    // ADMIN이거나 파일이 연결된 모든 대상의 소유자일 때만 삭제한다. 연결 정보가 없는 파일은 ADMIN만 삭제할 수 있다.
    @Transactional
    public void deleteFile(Long fileId, CustomUserDetails userDetails) {
        if (userDetails == null) {
            throw new AccessDeniedException("파일을 삭제할 권한이 없습니다.");
        }
        if (!"ADMIN".equals(userDetails.getRoleCode())) {
            List<FileLink> links = fileLinkRepository.findByFileId(fileId);
            if (links.isEmpty() || !links.stream().allMatch(link -> isOwner(link, userDetails.getUserId()))) {
                throw new AccessDeniedException("파일을 삭제할 권한이 없습니다.");
            }
        }
        deleteFile(fileId);
    }

    // 요청에 담긴 파일 ID가 실제로 해당 대상에 속한 파일일 때만 삭제한다.
    @Transactional
    public void deleteFileOfTarget(Long fileId, String targetType, Long targetId) {
        List<FileLink> links = fileLinkRepository.findByFileId(fileId);
        boolean belongsToTarget = !links.isEmpty() && links.stream().allMatch(link ->
                targetType.equals(link.getTargetType()) && Objects.equals(targetId, link.getTargetId()));
        if (!belongsToTarget) {
            throw new AccessDeniedException("해당 대상에 속한 파일이 아닙니다.");
        }
        deleteFile(fileId);
    }

    private boolean isOwner(FileLink link, Long userId) {
        Long targetId = link.getTargetId();
        return switch (link.getTargetType()) {
            case TARGET_USER -> Objects.equals(targetId, userId);
            case TARGET_EVENT -> eventRepository.findManagerUserIdByEventId(targetId)
                    .filter(managerId -> managerId.equals(userId))
                    .isPresent();
            case TARGET_BOOTH -> Objects.equals(boothRepository.findBoothAdminUserIdById(targetId), userId);
            default -> false;
        };
    }

    // 호출하는 쪽에서 권한을 확인한 뒤에만 사용한다.
    @Transactional
    public void deleteFile(Long fileId) {
        File file = fileRepository.findById(fileId)
                .orElseThrow(() -> new CustomException(HttpStatus.NOT_FOUND, "파일을 찾을 수 없습니다."));

        // 연관된 FileLink들 먼저 삭제
        List<FileLink> fileLinks = fileLinkRepository.findByFileId(fileId);
        fileLinkRepository.deleteAll(fileLinks);

        // S3 파일 삭제 (주석처리)
        // awsS3Service.deleteFile(file.getFileUrl());
        
        // 로컬 파일 삭제
        localFileService.deleteFile(file.getFileUrl());
        fileRepository.delete(file);
    }

    @Transactional
    public void deleteFileByS3Key(String s3Key) {
        File file = fileRepository.findByFileUrlContaining(s3Key)
                .orElseThrow(() -> new CustomException(HttpStatus.NOT_FOUND, "파일을 찾을 수 없습니다."));

        // 연관된 FileLink들 먼저 삭제
        List<FileLink> fileLinks = fileLinkRepository.findByFileId(file.getId());
        fileLinkRepository.deleteAll(fileLinks);

        // S3 파일 삭제 (주석처리)
        // awsS3Service.deleteFile(file.getFileUrl());
        
        // 로컬 파일 삭제
        localFileService.deleteFile(file.getFileUrl());
        fileRepository.delete(file);
    }

    @Transactional
    public String moveFileToEvent(String currentS3Key, Long eventId, String usage) {
        // 현재 파일 찾기
        File currentFile = fileRepository.findByFileUrlContaining(currentS3Key)
                .orElseThrow(() -> new CustomException(HttpStatus.NOT_FOUND, "이동할 파일을 찾을 수 없습니다."));
        
        // S3에서 파일 존재 여부 확인
        try {
            // S3 파일 존재 확인 (주석처리)
            // if (!awsS3Service.fileExists(currentS3Key)) {
            if (!localFileService.fileExists(currentS3Key)) {
                log.warn("S3 파일이 존재하지 않음 - Key: {}, 파일 이동 건너뜀", currentS3Key);
                // 파일이 이미 이동되었거나 삭제된 경우, CDN URL 반환
                // return awsS3Service.getCdnUrl(currentS3Key);
                return localFileService.getCdnUrl(currentS3Key);
            }
        } catch (Exception e) {
            log.error("S3 파일 존재 확인 실패 - Key: {}, 오류: {}", currentS3Key, e.getMessage());
            throw new CustomException(HttpStatus.INTERNAL_SERVER_ERROR, 
                "파일 존재 확인 중 오류가 발생했습니다: " + e.getMessage());
        }
        
        // 새 경로 생성 (events/{eventId}/{usage})
        String newDirectoryPrefix = "events/" + eventId + "/" + usage;
        // S3 파일 이동 (주석처리)
        // String newS3Key = awsS3Service.moveToPermanent(currentS3Key, newDirectoryPrefix);
        
        // 로컬 파일 이동
        String newS3Key = localFileService.moveToPermanent(currentS3Key, newDirectoryPrefix);
        
        // 새로운 File 엔티티 생성 (기존 정보 복사 + 새 정보 설정)
        File newFile = File.builder()
                .fileUrl(newS3Key)
                .referenced(currentFile.isReferenced())
                .fileType(currentFile.getFileType())
                .directory(newDirectoryPrefix)
                .originalFileName(currentFile.getOriginalFileName())
                .storedFileName(extractFileName(newS3Key))
                .fileSize(currentFile.getFileSize())
                .thumbnail(currentFile.isThumbnail())
                .build();
        
        // 기존 FileLink들 삭제
        List<FileLink> oldFileLinks = fileLinkRepository.findByFileId(currentFile.getId());
        fileLinkRepository.deleteAll(oldFileLinks);
        
        // 기존 File 엔티티 삭제
        fileRepository.delete(currentFile);
        
        // 새 File 엔티티 저장
        File savedNewFile = fileRepository.save(newFile);
        
        // 새로운 FileLink 생성 (Event 연결)
        createFileLink(savedNewFile, "EVENT", eventId);
        
        log.info("파일 이동 완료 - EventId: {}, 기존 Key: {}, 새 Key: {}", eventId, currentS3Key, newS3Key);
        // return awsS3Service.getCdnUrl(newS3Key);
        return localFileService.getCdnUrl(newS3Key);
    }

    @Transactional
    public String moveFileToBooth(String currentS3Key, Long eventId, Long boothId, String usage) {
        // 현재 파일 찾기
        File currentFile = fileRepository.findByFileUrlContaining(currentS3Key)
                .orElseThrow(() -> new CustomException(HttpStatus.NOT_FOUND, "이동할 파일을 찾을 수 없습니다."));

        // S3에서 파일 존재 여부 확인
        try {
            // S3 파일 존재 확인 (주석처리)
            // if (!awsS3Service.fileExists(currentS3Key)) {
            if (!localFileService.fileExists(currentS3Key)) {
                log.warn("S3 파일이 존재하지 않음 - Key: {}, 파일 이동 건너뜀", currentS3Key);
                // 파일이 이미 이동되었거나 삭제된 경우, CDN URL 반환
                // return awsS3Service.getCdnUrl(currentS3Key);
                return localFileService.getCdnUrl(currentS3Key);
            }
        } catch (Exception e) {
            log.error("S3 파일 존재 확인 실패 - Key: {}, 오류: {}", currentS3Key, e.getMessage());
            throw new CustomException(HttpStatus.INTERNAL_SERVER_ERROR,
                    "파일 존재 확인 중 오류가 발생했습니다: " + e.getMessage());
        }

        // 새 경로 생성
        String newDirectoryPrefix = "events/" + eventId + "/booths/" + boothId + "/" + usage;
        // S3 파일 이동 (주석처리)
        // String newS3Key = awsS3Service.moveToPermanent(currentS3Key, newDirectoryPrefix);
        
        // 로컬 파일 이동
        String newS3Key = localFileService.moveToPermanent(currentS3Key, newDirectoryPrefix);

        // 새로운 File 엔티티 생성 (기존 정보 복사 + 새 정보 설정)
        File newFile = File.builder()
                .fileUrl(newS3Key)
                .referenced(currentFile.isReferenced())
                .fileType(currentFile.getFileType())
                .directory(newDirectoryPrefix)
                .originalFileName(currentFile.getOriginalFileName())
                .storedFileName(extractFileName(newS3Key))
                .fileSize(currentFile.getFileSize())
                .thumbnail(currentFile.isThumbnail())
                .build();

        // 기존 FileLink들 삭제
        List<FileLink> oldFileLinks = fileLinkRepository.findByFileId(currentFile.getId());
        fileLinkRepository.deleteAll(oldFileLinks);

        // 기존 File 엔티티 삭제
        fileRepository.delete(currentFile);

        // 새 File 엔티티 저장
        File savedNewFile = fileRepository.save(newFile);

        // 새로운 FileLink 생성 (BOOTH 연결)
        createFileLink(savedNewFile, "BOOTH", boothId);

        log.info("파일 이동 완료 - 기존 Key: {}, 새 Key: {}", currentS3Key, newS3Key);
        // return awsS3Service.getCdnUrl(newS3Key);
        return localFileService.getCdnUrl(newS3Key);
    }

    private String extractFileName(String key) {
        if (key == null || key.isEmpty()) {
            return "unknown";
        }
        return key.contains("/") ? key.substring(key.lastIndexOf('/') + 1) : key;
    }
}
