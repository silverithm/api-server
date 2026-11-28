package com.silverithm.vehicleplacementsystem.service;

import com.silverithm.vehicleplacementsystem.config.ThreadConfig.ChatNotificationExecutor;
import com.silverithm.vehicleplacementsystem.dto.ChatTaskDto;
import com.silverithm.vehicleplacementsystem.dto.FCMNotificationRequestDTO;
import com.silverithm.vehicleplacementsystem.dto.MentionTargetsDto;
import com.silverithm.vehicleplacementsystem.entity.ChatMessage;
import com.silverithm.vehicleplacementsystem.entity.ChatMessageTask;
import com.silverithm.vehicleplacementsystem.entity.ChatParticipant;
import com.silverithm.vehicleplacementsystem.entity.ChatPersonRef;
import com.silverithm.vehicleplacementsystem.entity.Member;
import com.silverithm.vehicleplacementsystem.entity.WorkTask;
import com.silverithm.vehicleplacementsystem.exception.CustomException;
import com.silverithm.vehicleplacementsystem.repository.ChatMessageRepository;
import com.silverithm.vehicleplacementsystem.repository.ChatMessageTaskRepository;
import com.silverithm.vehicleplacementsystem.repository.ChatParticipantRepository;
import com.silverithm.vehicleplacementsystem.repository.ElderRepository;
import com.silverithm.vehicleplacementsystem.repository.MemberRepository;
import com.silverithm.vehicleplacementsystem.repository.WorkTaskRepository;
import com.silverithm.vehicleplacementsystem.util.PushPreview;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 팀을 부른 채팅 글 → 업무. 글에 '@요양팀'이 있으면 업무가 생기고, 방의 누구나 맡기·전달·완료한다.
 * 업무진행도(WorkTask)에 짝 업무가 함께 만들어져 수행도가 따라간다.
 *
 * <p>알림: 팀을 불렀을 때는 {@link ChatService#sendMessageNotification}가 보내는 글 알림의 제목만 바꾼다
 * (같은 사람에게 푸시가 두 번 가지 않게). 전달·완료 알림은 여기서 보낸다.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ChatTaskService {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    static final int WORK_CONTENT_CHARS = 200;
    private static final int NAME_MAX = 50;

    private final ChatMessageTaskRepository tasks;
    private final ChatMessageRepository messages;
    private final ChatParticipantRepository participants;
    private final MemberRepository members;
    private final ElderRepository elders;
    private final WorkTaskRepository workTasks;
    private final WorkTaskPeople people;
    private final NotificationService notificationService;
    private final ResourceScopeGuard resourceScopeGuard;
    private final ChatNotificationExecutor notificationExecutor;

    // ───────────── 팀 ─────────────

    /** 채팅 식별자 → 팀 (팀 없는 사람·관리자 계정은 빠진다) */
    @Transactional(readOnly = true)
    public Map<String, String> teamsByUserId(Collection<String> userIds) {
        Map<Long, String> userIdByMemberId = new HashMap<>();
        for (String userId : userIds) {
            Long memberId = ChatPersonRef.of(userId).memberId();
            if (memberId != null) {
                userIdByMemberId.put(memberId, userId);
            }
        }
        Map<String, String> result = new LinkedHashMap<>();
        for (Member m : members.findAllById(userIdByMemberId.keySet())) {
            String team = MemberTeams.teamOf(m);
            if (team != null) {
                result.put(userIdByMemberId.get(m.getId()), team);
            }
        }
        return result;
    }

    /** 글에서 '@팀' 토큰으로 불린 팀 — 방에 있는 팀만, 글에 나온 순서대로 */
    static List<String> mentionedTeams(String content, Collection<String> teamsPresent) {
        if (content == null || content.isBlank()) {
            return List.of();
        }
        Map<Integer, String> byPosition = new java.util.TreeMap<>();
        for (String team : teamsPresent) {
            int at = indexOfToken(content, team);
            if (at >= 0) {
                byPosition.put(at, team);
            }
        }
        return new ArrayList<>(byPosition.values());
    }

    /** '@이름' 뒤에 글자·숫자가 이어지면 다른 말이다(@사무팀장 ≠ @사무팀) — 기존 멘션과 같은 규칙 */
    static int indexOfToken(String content, String name) {
        if (content == null || name == null || name.isBlank()) {
            return -1;
        }
        String token = "@" + name;
        int from = 0;
        while (true) {
            int idx = content.indexOf(token, from);
            if (idx < 0) {
                return -1;
            }
            int after = idx + token.length();
            if (after >= content.length() || !Character.isLetterOrDigit(content.charAt(after))) {
                return idx;
            }
            from = after;
        }
    }

    // ───────────── 만들기 ─────────────

    /**
     * 글에 팀 멘션이 있으면 업무와 짝 업무(업무진행도)를 만든다. 없으면 null.
     * 업무진행도 쪽 생성 알림은 보내지 않는다 — 채팅 알림이 대신한다.
     */
    @Transactional
    public ChatTaskDto createForMessage(Long messageId) {
        ChatMessage message = messages.findById(messageId).orElse(null);
        if (message == null || message.getType() != ChatMessage.MessageType.TEXT
                || Boolean.TRUE.equals(message.getIsDeleted()) || tasks.existsByMessageId(messageId)) {
            return null;
        }
        Long roomId = message.getChatRoom().getId();
        List<ChatParticipant> active = participants.findByChatRoomIdAndIsActiveTrueOrderByJoinedAtAsc(roomId);
        Set<String> present = new LinkedHashSet<>(
                teamsByUserId(active.stream().map(ChatParticipant::getUserId).toList()).values());
        List<String> mentioned = mentionedTeams(message.getContent(), present);
        if (mentioned.isEmpty()) {
            return null;
        }

        WorkTask work = new WorkTask(message.getChatRoom().getCompany(), message.getSenderId(),
                clip(message.getSenderName()));
        String label = "[" + String.join("·", mentioned) + "] ";
        String text = message.getContent().strip();
        work.fill(label + (text.length() > WORK_CONTENT_CHARS ? text.substring(0, WORK_CONTENT_CHARS) : text),
                "NORMAL", 0, null);
        work.linkChatSource(roomId, messageId);
        WorkTask savedWork = workTasks.save(work);

        ChatMessageTask task = new ChatMessageTask(messageId, roomId, message.getChatRoom().getCompany().getId(), mentioned);
        task.linkWorkTask(savedWork.getId());
        return ChatTaskDto.from(tasks.save(task));
    }

    @Transactional(readOnly = true)
    public Map<Long, ChatTaskDto> tasksOf(Collection<Long> messageIds) {
        if (messageIds.isEmpty()) {
            return Map.of();
        }
        return tasks.findByMessageIdIn(messageIds).stream()
                .collect(Collectors.toMap(ChatMessageTask::getMessageId, ChatTaskDto::from, (a, b) -> a));
    }

    /** 글을 지우면 업무와 짝 업무도 함께 지운다 */
    @Transactional
    public void deleteForMessage(Long messageId) {
        tasks.findByMessageId(messageId).ifPresent(task -> {
            if (task.getWorkTaskId() != null) {
                workTasks.deleteById(task.getWorkTaskId());
            }
            tasks.delete(task);
        });
    }

    /** 방을 지우면 그 방의 업무와 업무진행도의 짝 업무도 함께 지운다 */
    @Transactional
    public void deleteForRoom(Long roomId) {
        for (ChatMessageTask task : tasks.findByRoomId(roomId)) {
            if (task.getWorkTaskId() != null) {
                workTasks.deleteById(task.getWorkTaskId());
            }
            tasks.delete(task);
        }
    }

    // ───────────── 맡기 · 전달 · 완료 · 되돌리기 ─────────────

    private record Ctx(ChatMessage message, ChatMessageTask task, ChatParticipant caller) {
    }

    private Ctx context(Long messageId, String callerId) {
        ChatMessage message = messages.findById(messageId)
                .orElseThrow(() -> new CustomException("메시지를 찾을 수 없습니다", HttpStatus.NOT_FOUND));
        resourceScopeGuard.requireSameCompany(message.getChatRoom().getCompany());
        ChatPersonRef ref = ChatPersonRef.of(callerId);
        ChatParticipant caller = participants
                .findActiveByRoomAndPerson(message.getChatRoom().getId(), ref.memberId(), ref.appUserId())
                .orElseThrow(() -> new CustomException("채팅방 참가자만 할 수 있어요", HttpStatus.FORBIDDEN));
        ChatMessageTask task = tasks.findByMessageId(messageId)
                .orElseThrow(() -> new CustomException("업무가 있는 글이 아니에요", HttpStatus.NOT_FOUND));
        return new Ctx(message, task, caller);
    }

    /** 내가 할게요 */
    @Transactional
    public ChatMessage take(Long messageId, String callerId) {
        Ctx c = context(messageId, callerId);
        requireNotDone(c.task());
        if (c.task().getAssigneeId() != null && !c.task().getAssigneeId().equals(c.caller().getUserId())
                && ChatMessageTask.ASSIGNED.equals(c.task().getStatus())) {
            throw new CustomException(c.task().getAssigneeName() + "님이 이미 맡았어요", HttpStatus.CONFLICT);
        }
        assign(c, c.caller().getUserId(), c.caller().getUserName());
        return c.message();
    }

    /** 전달 — 같은 방 참가자에게 맡긴다. 이름은 서버가 명단에서 찾는다 */
    @Transactional
    public ChatMessage assignTo(Long messageId, String callerId, String userId) {
        Ctx c = context(messageId, callerId);
        requireNotDone(c.task());
        ChatPersonRef ref = ChatPersonRef.of(userId);
        ChatParticipant target = participants
                .findActiveByRoomAndPerson(c.message().getChatRoom().getId(), ref.memberId(), ref.appUserId())
                .orElseThrow(() -> new CustomException("이 방에 있는 사람에게만 전달할 수 있어요", HttpStatus.BAD_REQUEST));
        assign(c, target.getUserId(), target.getUserName());
        if (!target.getUserId().equals(c.caller().getUserId())) {
            notifyAfterCommit(target.getUserId(), target.getUserName(),
                    c.caller().getUserName() + " — 업무를 맡겼어요", c.message(), c.caller().getUserId());
        }
        return c.message();
    }

    @Transactional
    public ChatMessage complete(Long messageId, String callerId) {
        Ctx c = context(messageId, callerId);
        if (c.task().isDone()) {
            return c.message(); // 이미 끝난 것 — 그대로
        }
        c.task().complete(c.caller().getUserId(), clip(c.caller().getUserName()), LocalDateTime.now(SEOUL));
        tasks.save(c.task());
        withWorkTask(c.task(), w -> w.changeProgress(WorkTask.DONE));

        String senderId = c.message().getSenderId();
        if (senderId != null && !senderId.equals(c.caller().getUserId())) {
            notifyAfterCommit(senderId, c.message().getSenderName(),
                    c.caller().getUserName() + " — 업무를 완료했어요", c.message(), c.caller().getUserId());
        }
        return c.message();
    }

    @Transactional
    public ChatMessage reopen(Long messageId, String callerId) {
        Ctx c = context(messageId, callerId);
        if (!c.task().isDone()) {
            return c.message();
        }
        c.task().reopen();
        tasks.save(c.task());
        withWorkTask(c.task(), w -> w.changeProgress(0));
        return c.message();
    }

    private void assign(Ctx c, String userId, String userName) {
        String name = clip(userName);
        c.task().assignTo(userId, name, clip(c.caller().getUserName()), LocalDateTime.now(SEOUL));
        tasks.save(c.task());
        withWorkTask(c.task(), w -> w.reconcileAssignees(Map.of(userId, name)));
    }

    private void withWorkTask(ChatMessageTask task, java.util.function.Consumer<WorkTask> change) {
        if (task.getWorkTaskId() == null) {
            return;
        }
        workTasks.findById(task.getWorkTaskId()).ifPresent(w -> {
            change.accept(w);
            workTasks.save(w);
        });
    }

    private static void requireNotDone(ChatMessageTask task) {
        if (task.isDone()) {
            throw new CustomException("이미 끝난 업무예요. 되돌린 뒤에 맡겨 주세요", HttpStatus.CONFLICT);
        }
    }

    // ───────────── 알림 ─────────────

    /**
     * 글 알림에서 '팀 호출'로 알릴 사람 — 이 글이 부른 팀에 속한 참가자 → 팀 이름.
     * 글에 업무가 없으면 비어 있다.
     */
    @Transactional(readOnly = true)
    public Map<String, String> calledTeamsFor(Long messageId, Collection<String> userIds) {
        ChatMessageTask task = tasks.findByMessageId(messageId).orElse(null);
        if (task == null) {
            return Map.of();
        }
        Set<String> called = new LinkedHashSet<>(task.teamList());
        Map<String, String> result = new HashMap<>();
        teamsByUserId(userIds).forEach((userId, team) -> {
            if (called.contains(team)) {
                result.put(userId, team);
            }
        });
        return result;
    }

    /** "요양팀을" / "야간반을" 처럼 받침에 맞춰 목적격 조사를 붙인다 */
    public static String withObjectParticle(String word) {
        if (word == null || word.isEmpty()) {
            return "";
        }
        char last = word.charAt(word.length() - 1);
        boolean hangul = last >= 0xAC00 && last <= 0xD7A3;
        boolean batchim = hangul && (last - 0xAC00) % 28 != 0;
        return word + (batchim ? "을" : "를");
    }

    private void notifyAfterCommit(String userId, String userName, String title, ChatMessage message, String actorId) {
        Runnable send = () -> notificationExecutor.execute(() -> {
            try {
                String token = people.fcmTokenOf(userId).orElse("");
                notificationService.sendAndSaveNotification(FCMNotificationRequestDTO.builder()
                        .recipientToken(token)
                        .title(title)
                        .message(PushPreview.of(message.getDisplayContent()))
                        .recipientUserId(userId)
                        .recipientUserName(userName)
                        .type("CHAT")
                        .relatedEntityId(message.getChatRoom().getId())
                        .relatedEntityType("chatRoom")
                        .actorId(actorId == null ? "" : actorId)
                        .data(Map.of(
                                "type", "chat",
                                "roomId", String.valueOf(message.getChatRoom().getId()),
                                "messageId", String.valueOf(message.getId()),
                                "mention", "true"))
                        .build());
            } catch (Exception e) {
                log.error("[ChatTask] 알림 전송 실패: userId={}, error={}", userId, e.getMessage());
            }
        });
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    send.run();
                }
            });
        } else {
            send.run();
        }
    }

    // ───────────── 멘션 대상 ─────────────

    /** 이 방에 있는 팀(참가자가 한 명 이상인 팀만)과 기관의 어르신 */
    @Transactional(readOnly = true)
    public MentionTargetsDto mentionTargets(Long roomId, String callerId) {
        List<ChatParticipant> active = participants.findByChatRoomIdAndIsActiveTrueOrderByJoinedAtAsc(roomId);
        ChatPersonRef me = ChatPersonRef.of(callerId);
        ChatParticipant caller = active.stream()
                .filter(p -> (me.memberId() != null && me.memberId().equals(p.getMemberId()))
                        || (me.appUserId() != null && me.appUserId().equals(p.getAppUserId())))
                .findFirst()
                .orElseThrow(() -> new CustomException("채팅방 참가자가 아닙니다", HttpStatus.FORBIDDEN));
        Long companyId = caller.getChatRoom().getCompany().getId();
        resourceScopeGuard.requireSameCompany(caller.getChatRoom().getCompany());

        Map<String, String> teamOf = teamsByUserId(active.stream().map(ChatParticipant::getUserId).toList());
        Map<Long, Member> memberById = new HashMap<>();
        members.findAllById(active.stream().map(ChatParticipant::getMemberId).filter(java.util.Objects::nonNull).toList())
                .forEach(m -> memberById.put(m.getId(), m));

        Map<String, List<MentionTargetsDto.Member>> byTeam = new LinkedHashMap<>();
        for (ChatParticipant p : active) {
            String team = teamOf.get(p.getUserId());
            if (team == null) {
                continue;
            }
            Member m = p.getMemberId() == null ? null : memberById.get(p.getMemberId());
            byTeam.computeIfAbsent(team, k -> new ArrayList<>()).add(new MentionTargetsDto.Member(
                    p.getUserId(), p.getUserName(), m == null ? null : MemberTeams.positionName(m)));
        }
        List<MentionTargetsDto.Team> teams = new ArrayList<>();
        for (String preset : MemberTeams.PRESETS) {
            if (byTeam.containsKey(preset)) {
                teams.add(new MentionTargetsDto.Team(preset, byTeam.remove(preset)));
            }
        }
        byTeam.keySet().stream().sorted().forEach(name -> teams.add(new MentionTargetsDto.Team(name, byTeam.get(name))));

        List<MentionTargetsDto.Elder> elderList = elders.findAllInCompanyScope(companyId).stream()
                .filter(e -> e.getName() != null && !e.getName().isBlank())
                .map(e -> new MentionTargetsDto.Elder(e.getId(), e.getName()))
                .sorted(Comparator.comparing(MentionTargetsDto.Elder::name))
                .toList();
        return new MentionTargetsDto(teams, elderList);
    }

    private static String clip(String name) {
        if (name == null) {
            return null;
        }
        return name.length() > NAME_MAX ? name.substring(0, NAME_MAX) : name;
    }
}
