package com.silverithm.vehicleplacementsystem.service;

import com.silverithm.vehicleplacementsystem.dto.NoticeAttachmentDTO;
import com.silverithm.vehicleplacementsystem.entity.Member;
import com.silverithm.vehicleplacementsystem.entity.NoticeAttachment;
import com.silverithm.vehicleplacementsystem.exception.CustomException;
import com.silverithm.vehicleplacementsystem.repository.MemberRepository;
import com.silverithm.vehicleplacementsystem.repository.NoticeAttachmentRepository;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

/**
 * 공지 첨부 — 올리기, 공지에 붙은 목록 읽기, 통째로 바꾸기.
 * 올리는 곳은 결재 첨부와 같다: 저장 → 유예 접근 부여 → 공지에 연결되면 기관 귀속으로 접근.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class NoticeAttachmentService {

    public static final int MAX_PER_NOTICE = 10;
    public static final long MAX_FILE_BYTES = 20L * 1024 * 1024;
    private static final String CATEGORY = "notices";

    private final NoticeAttachmentRepository repository;
    private final FileStorageService fileStorageService;
    private final FileAccessGuard fileAccessGuard;
    private final WorkTaskAccess access;
    private final MemberRepository memberRepository;

    /** 관리자이거나 NOTICE_MANAGE 권한이 있는 직원만 올릴 수 있다 */
    @Transactional(readOnly = true)
    public WorkTaskAccess.Caller requireCanManage() {
        WorkTaskAccess.Caller caller = access.requireCaller();
        if (caller.admin()) {
            return caller;
        }
        boolean allowed = false;
        try {
            allowed = memberRepository.findById(Long.valueOf(caller.personId()))
                    .map(m -> m.getPermissions() != null && m.getPermissions().contains("NOTICE_MANAGE"))
                    .orElse(false);
        } catch (NumberFormatException ignored) {
            // 직원 식별자가 아니면 권한 없음
        }
        if (!allowed) {
            throw new CustomException("공지를 올릴 권한이 없어요", HttpStatus.FORBIDDEN);
        }
        return caller;
    }

    public NoticeAttachmentDTO upload(UserDetails userDetails, MultipartFile file) throws IOException {
        requireCanManage();
        if (file == null || file.isEmpty()) {
            throw new CustomException("파일이 비어 있어요", HttpStatus.BAD_REQUEST);
        }
        if (file.getSize() > MAX_FILE_BYTES) {
            throw new CustomException("파일 하나는 20MB까지 올릴 수 있어요", HttpStatus.BAD_REQUEST);
        }
        String original = file.getOriginalFilename();
        String extension = original != null && original.contains(".")
                ? original.substring(original.lastIndexOf('.') + 1).toLowerCase() : "";
        boolean image = FileContentTypeResolver.isImageExtension(extension)
                || fileStorageService.probeContentType(file).startsWith("image/");
        if (!image && !extension.matches("hwp|hwpx|doc|docx|pdf|xls|xlsx|ppt|pptx|txt|csv|zip")) {
            throw new CustomException("올릴 수 없는 파일 형식이에요", HttpStatus.BAD_REQUEST);
        }

        FileStorageService.StoredUpload stored = fileStorageService.storeUpload(file, CATEGORY);
        fileAccessGuard.grantUploadGrace(userDetails, stored.path());
        if (stored.isConverted()) {
            fileAccessGuard.grantUploadGrace(userDetails, stored.originalPath());
        }
        return new NoticeAttachmentDTO(null, fileStorageService.getFileUrl(stored.path()), stored.fileName(),
                stored.size(), stored.contentType(), stored.isImage() ? NoticeAttachment.IMAGE : NoticeAttachment.FILE);
    }

    /** 요청의 첨부가 있으면 통째로 바꾼다. null이면 그대로 둔다. 빈 목록이면 모두 지운다. */
    @Transactional
    public void replaceIfPresent(Long noticeId, List<NoticeAttachmentDTO> wanted) {
        if (wanted == null) {
            return;
        }
        if (wanted.size() > MAX_PER_NOTICE) {
            throw new CustomException("첨부는 공지 하나에 10개까지예요", HttpStatus.BAD_REQUEST);
        }
        List<NoticeAttachment> rows = new ArrayList<>();
        int order = 0;
        for (NoticeAttachmentDTO a : wanted) {
            if (a == null || a.getFileUrl() == null || a.getFileUrl().isBlank()
                    || a.getFileName() == null || a.getFileName().isBlank()) {
                throw new CustomException("첨부 정보가 올바르지 않아요", HttpStatus.BAD_REQUEST);
            }
            if (a.getFileUrl().length() > 1000 || a.getFileName().length() > 500) {
                throw new CustomException("첨부 이름이나 주소가 너무 길어요", HttpStatus.BAD_REQUEST);
            }
            String kind = NoticeAttachment.IMAGE.equalsIgnoreCase(a.getKind()) ? NoticeAttachment.IMAGE : NoticeAttachment.FILE;
            rows.add(new NoticeAttachment(noticeId, kind, a.getFileUrl(), a.getFileName(), a.getFileSize(),
                    a.getMimeType(), order++));
        }
        repository.deleteByNoticeId(noticeId);
        repository.flush();
        repository.saveAll(rows);
    }

    @Transactional(readOnly = true)
    public List<NoticeAttachmentDTO> of(Long noticeId) {
        return repository.findByNoticeIdOrderBySortOrderAscIdAsc(noticeId).stream()
                .map(NoticeAttachmentDTO::fromEntity).toList();
    }

    /** 목록에서 공지마다 묻지 않고 한 번에 모아 온다 */
    @Transactional(readOnly = true)
    public Map<Long, List<NoticeAttachmentDTO>> ofAll(Collection<Long> noticeIds) {
        if (noticeIds.isEmpty()) {
            return new HashMap<>();
        }
        return repository.findByNoticeIdInOrderBySortOrderAscIdAsc(noticeIds).stream()
                .collect(Collectors.groupingBy(NoticeAttachment::getNoticeId,
                        Collectors.mapping(NoticeAttachmentDTO::fromEntity, Collectors.toList())));
    }

    @Transactional
    public void deleteAll(Long noticeId) {
        repository.deleteByNoticeId(noticeId);
    }
}
