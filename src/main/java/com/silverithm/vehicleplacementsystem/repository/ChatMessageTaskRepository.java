package com.silverithm.vehicleplacementsystem.repository;

import com.silverithm.vehicleplacementsystem.entity.ChatMessageTask;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ChatMessageTaskRepository extends JpaRepository<ChatMessageTask, Long> {

    Optional<ChatMessageTask> findByMessageId(Long messageId);

    List<ChatMessageTask> findByMessageIdIn(Collection<Long> messageIds);

    boolean existsByMessageId(Long messageId);
}
