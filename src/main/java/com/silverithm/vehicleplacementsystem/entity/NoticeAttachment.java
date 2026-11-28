package com.silverithm.vehicleplacementsystem.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 공지 첨부 한 건 — 이미지(IMAGE) 또는 파일(FILE) */
@Entity
@Table(name = "notice_attachment", indexes = @Index(name = "idx_notice_attachment_notice",
        columnList = "notice_id, sort_order"))
@Getter
@NoArgsConstructor
public class NoticeAttachment {

    public static final String IMAGE = "IMAGE";
    public static final String FILE = "FILE";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "notice_id", nullable = false)
    private Long noticeId;

    @Column(nullable = false, length = 10)
    private String kind;

    @Column(name = "file_url", nullable = false, length = 1000)
    private String fileUrl;

    @Column(name = "file_name", nullable = false, length = 500)
    private String fileName;

    @Column(name = "file_size")
    private Long fileSize;

    @Column(name = "mime_type", length = 100)
    private String mimeType;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    public NoticeAttachment(Long noticeId, String kind, String fileUrl, String fileName, Long fileSize,
                            String mimeType, int sortOrder) {
        this.noticeId = noticeId;
        this.kind = kind;
        this.fileUrl = fileUrl;
        this.fileName = fileName;
        this.fileSize = fileSize;
        this.mimeType = mimeType;
        this.sortOrder = sortOrder;
    }

    @PrePersist
    void onCreate() {
        createdAt = LocalDateTime.now();
    }
}
