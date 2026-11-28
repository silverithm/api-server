package com.silverithm.vehicleplacementsystem.repository;

import com.silverithm.vehicleplacementsystem.entity.NoticeAttachment;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface NoticeAttachmentRepository extends JpaRepository<NoticeAttachment, Long> {

    List<NoticeAttachment> findByNoticeIdOrderBySortOrderAscIdAsc(Long noticeId);

    List<NoticeAttachment> findByNoticeIdInOrderBySortOrderAscIdAsc(Collection<Long> noticeIds);

    void deleteByNoticeId(Long noticeId);
}
