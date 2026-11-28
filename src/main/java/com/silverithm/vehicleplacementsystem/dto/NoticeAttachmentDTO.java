package com.silverithm.vehicleplacementsystem.dto;

import com.silverithm.vehicleplacementsystem.entity.NoticeAttachment;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** 공지 첨부 — 요청(id 없음)과 응답(id 있음)이 같은 모양 */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class NoticeAttachmentDTO {
    private Long id;
    private String fileUrl;
    private String fileName;
    private Long fileSize;
    private String mimeType;
    private String kind;

    public static NoticeAttachmentDTO fromEntity(NoticeAttachment a) {
        return new NoticeAttachmentDTO(a.getId(), a.getFileUrl(), a.getFileName(), a.getFileSize(),
                a.getMimeType(), a.getKind());
    }
}
