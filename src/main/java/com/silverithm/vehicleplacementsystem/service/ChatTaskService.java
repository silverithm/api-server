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
import java.time.LocalDate;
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
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 채팅 글 → 업무. '@요양팀'만 쓰면 그냥 호출(알림)이고, 보낸 사람이 '업무로 등록'을 고르거나 나중에
 * '업무로 만들기'를 눌렀을 때만 업무가 생긴다. 업무가 되면 방의 누구나 맡는다.
 * 이미 누가 맡은 업무의 전달·완료, 완료 되돌리기, '업무 아님'은 권한이 있는 사람만 한다(아래 표).
 * 업무진행도(WorkTask)에 짝 업무가 함께 만들어져 수행도가 따라간다.
 *
 * <p>알림: 팀을 불렀을 때는 ChatService가 보내는 글 알림의 제목만 바꾼다
 * (같은 사람에게 푸시가 두 번 가지 않게). 전달·완료·업무로 만들기 알림은 여기서 보낸다.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ChatTaskService {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    static final int WORK_CONTENT_CHARS = 200;
    /** chat_message_task.work_content_auto 칸 크기 — 업무진행도 내용(300자)보다 작게 잘라 둔다 */
    static final int AUTO_CONTENT_MAX = 260;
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
    private final TeamDirectory teamDirectory;
    private final ApplicationEventPublisher events;
    private final WorkTaskNotifier workNotifier;
    private final com.silverithm.vehicleplacementsystem.repository.ChatRoomRepository rooms;

    // ───────────── 팀 ─────────────

    /** 채팅 식별자 → 팀들(정렬 순서). 팀 없는 사람·관리자 계정은 빠진다 */
    @Transactional(readOnly = true)
    public Map<String, List<String>> teamsByUserId(Long companyId, Collection<String> userIds) {
        Map<Long, String> userIdByMemberId = new HashMap<>();
        for (String userId : userIds) {
            Long memberId = ChatPersonRef.of(userId).memberId();
            if (memberId != null) {
                userIdByMemberId.put(memberId, userId);
            }
        }
        Map<String, List<String>> result = new LinkedHashMap<>();
        teamDirectory.teamsByMemberId(companyId, userIdByMemberId.keySet())
                .forEach((memberId, names) -> result.put(userIdByMemberId.get(memberId), names));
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
     * 보낸 사람이 업무로 등록해 보낸 글 — 업무와 짝 업무(업무진행도)를 만든다. 팀은 글이 부른, 방에 있는 팀이며 없을 수도 있다.
     * 글자 글이 아니거나 지워졌거나 이미 업무가 있으면 null.
     * 업무진행도 쪽 생성 알림은 보내지 않는다 — 채팅 알림이 대신한다.
     */
    @Transactional
    public ChatTaskDto createForMessage(Long messageId, LocalDate dueDate) {
        ChatMessage message = messages.findById(messageId).orElse(null);
        if (message == null || message.getType() != ChatMessage.MessageType.TEXT
                || Boolean.TRUE.equals(message.getIsDeleted()) || tasks.existsByMessageId(messageId)) {
            return null;
        }
        List<String> mentioned = currentMentions(message);
        WorkTask work = newWorkTask(message, mentioned, dueDate);
        ChatMessageTask task = new ChatMessageTask(messageId, message.getChatRoom().getId(),
                message.getChatRoom().getCompany().getId(), mentioned);
        task.linkWorkTask(work.getId());
        task.rememberAutoContent(work.getContent());
        return ChatTaskDto.from(tasks.save(task), work);
    }

    /** 글이 지금 부르고 있는, 방에 있는 팀 */
    private List<String> currentMentions(ChatMessage message) {
        List<ChatParticipant> active =
                participants.findByChatRoomIdAndIsActiveTrueOrderByJoinedAtAsc(message.getChatRoom().getId());
        return mentionedTeams(message.getContent(),
                teamsPresent(message.getChatRoom().getCompany().getId(), active));
    }

    private WorkTask newWorkTask(ChatMessage message, List<String> teams, LocalDate dueDate) {
        WorkTask work = new WorkTask(message.getChatRoom().getCompany(), message.getSenderId(),
                clip(message.getSenderName()));
        work.fill(workContent(teams, message.getContent()), "NORMAL", 0, dueDate);
        work.linkChatSource(message.getChatRoom().getId(), message.getId());
        return workTasks.save(work);
    }

    /** 기한 글자 → 날짜. 비었거나 형식이 틀리거나 범위 밖이면 null (보낼 때는 조용히 무시) */
    public static LocalDate parseDueLenient(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            LocalDate d = LocalDate.parse(text.strip());
            return dueInRange(d) ? d : null;
        } catch (java.time.format.DateTimeParseException e) {
            return null;
        }
    }

    private static boolean dueInRange(LocalDate d) {
        LocalDate today = LocalDate.now(SEOUL);
        return !(d.isBefore(today.minusYears(1)) || d.isAfter(today.plusYears(3)));
    }

    /**
     * 업무로 만들기 — 이미 보낸 글을 보낸 사람·관리자가 업무로 올린다. 기한은 선택.
     * '업무 아님'으로 뺀 글이면 되살린다(새 짝 업무). 그 팀 사람들에게 알린다(누른 사람 제외).
     */
    @Transactional
    public ChatMessage makeTask(Long messageId, String callerId, LocalDate dueDate) {
        Ctx c = contextWithoutTask(messageId, callerId);
        if (!(isRequester(c) || isAdmin(c))) {
            throw new CustomException("보낸 사람·관리자만 업무로 만들 수 있어요", HttpStatus.FORBIDDEN);
        }
        ChatMessage message = c.message();
        if (message.getType() != ChatMessage.MessageType.TEXT || Boolean.TRUE.equals(message.getIsDeleted())) {
            throw new CustomException("글로 된 메시지만 업무로 만들 수 있어요", HttpStatus.BAD_REQUEST);
        }
        if (dueDate != null && !dueInRange(dueDate)) {
            throw new CustomException("기한 날짜를 다시 확인해 주세요", HttpStatus.BAD_REQUEST);
        }
        ChatMessageTask existing = tasks.findByMessageId(messageId).orElse(null);
        if (existing != null && !existing.isDismissed()) {
            throw new CustomException("이미 업무예요", HttpStatus.CONFLICT);
        }
        List<String> mentioned = currentMentions(message);
        WorkTask work = newWorkTask(message, mentioned, dueDate);
        ChatMessageTask task = existing;
        if (task == null) {
            task = new ChatMessageTask(messageId, message.getChatRoom().getId(),
                    message.getChatRoom().getCompany().getId(), mentioned);
        } else {
            task.revive(mentioned);
        }
        task.linkWorkTask(work.getId());
        task.rememberAutoContent(work.getContent());
        save(task);
        notifyTeamCalled(message, mentioned, c.caller().getUserName() + " — 업무로 올렸어요", c.caller().getUserId());
        return message;
    }

    @Transactional(readOnly = true)
    public Map<Long, ChatTaskDto> tasksOf(Collection<Long> messageIds) {
        if (messageIds.isEmpty()) {
            return Map.of();
        }
        List<ChatMessageTask> found = tasks.findByMessageIdIn(messageIds);
        Map<Long, WorkTask> workById = workTasks
                .findAllById(found.stream().map(ChatMessageTask::getWorkTaskId).filter(java.util.Objects::nonNull).toList())
                .stream().collect(Collectors.toMap(WorkTask::getId, w -> w, (a, b) -> a));
        return found.stream().collect(Collectors.toMap(ChatMessageTask::getMessageId,
                t -> ChatTaskDto.from(t, t.getWorkTaskId() == null ? null : workById.get(t.getWorkTaskId())),
                (a, b) -> a));
    }

    /** 방 참가자들이 속한 팀 전부 (중복 없이, 정렬 순서) */
    private Set<String> teamsPresent(Long companyId, List<ChatParticipant> active) {
        Set<String> present = new LinkedHashSet<>();
        teamsByUserId(companyId, active.stream().map(ChatParticipant::getUserId).toList())
                .values().forEach(present::addAll);
        return present;
    }

    /** 업무진행도에 들어갈 내용 — "[팀·팀] 본문", 본문은 200자까지 */
    static String workContent(List<String> teams, String content) {
        String text = content == null ? "" : content.strip();
        String clipped = text.length() > WORK_CONTENT_CHARS ? text.substring(0, WORK_CONTENT_CHARS) : text;
        String full = teams.isEmpty() ? clipped : "[" + String.join("·", teams) + "] " + clipped;
        return full.length() > AUTO_CONTENT_MAX ? full.substring(0, AUTO_CONTENT_MAX) : full;
    }

    /**
     * 글을 지울 때 — 아직 누가 맡지 않은(OPEN) 업무와 '업무 아님'의 짝 업무는 함께 지우고,
     * 누가 맡았거나 끝낸 것(ASSIGNED·DONE)은 짝 업무를 남기되 채팅과의 연결만 끊는다(일한 기록이 사라지면 안 된다).
     * 채팅 쪽 업무 행은 어느 쪽이든 지운다.
     */
    @Transactional
    public void deleteForMessage(Long messageId) {
        tasks.findByMessageId(messageId).ifPresent(this::removeKeepingHistory);
    }

    /** 방을 지울 때 — 글과 같은 규칙으로 방의 모든 업무를 정리한다 */
    @Transactional
    public void deleteForRoom(Long roomId) {
        tasks.findByRoomId(roomId).forEach(this::removeKeepingHistory);
    }

    private void removeKeepingHistory(ChatMessageTask task) {
        if (task.getWorkTaskId() != null) {
            if (task.isOpen() || task.isDismissed()) {
                workTasks.deleteById(task.getWorkTaskId());
            } else {
                workTasks.findById(task.getWorkTaskId()).ifPresent(w -> {
                    w.linkChatSource(null, null);
                    workTasks.save(w);
                });
            }
        }
        tasks.delete(task);
    }

    // ───────────── 글을 고쳤을 때 ─────────────

    /**
     * 글을 고친 뒤 — 업무를 새로 만들지도, 팀에 알리지도 않는다.
     * 업무가 있으면 짝 업무 내용을 따라 고치고, OPEN이면 팀도 다시 정한다(팀이 없어져도 일부러 만든 업무라 남긴다).
     * DISMISSED는 그대로.
     */
    @Transactional
    public void recheckAfterEdit(Long messageId) {
        ChatMessage message = messages.findById(messageId).orElse(null);
        if (message == null || message.getType() != ChatMessage.MessageType.TEXT
                || Boolean.TRUE.equals(message.getIsDeleted())) {
            return;
        }
        ChatMessageTask task = tasks.findByMessageId(messageId).orElse(null);
        if (task == null || task.isDismissed()) {
            return;
        }
        if (task.isOpen()) {
            task.changeTeams(currentMentions(message));
            save(task);
        }
        // 업무진행도에서 사람이 내용을 고쳤으면(채팅이 쓴 것과 다르면) 건드리지 않는다
        withWorkTask(task, w -> {
            boolean untouched = task.getWorkContentAuto() == null || w.getContent().equals(task.getWorkContentAuto());
            if (untouched) {
                String content = workContent(task.teamList(), message.getContent());
                w.fill(content, w.getImportance(), w.getProgress(), w.getDueDate());
                task.rememberAutoContent(content);
            }
        });
        save(task);
    }

    /** 팀을 부른 글·업무로 올린 글을 그 팀 사람들에게 — 행동한 사람 자신은 빠진다 */
    private void notifyTeamCalled(ChatMessage message, List<String> calledTeams, String title, String actorId) {
        if (calledTeams.isEmpty()) {
            return;
        }
        Long companyId = message.getChatRoom().getCompany().getId();
        List<ChatParticipant> active =
                participants.findByChatRoomIdAndIsActiveTrueOrderByJoinedAtAsc(message.getChatRoom().getId());
        Map<String, List<String>> teamsOf =
                teamsByUserId(companyId, active.stream().map(ChatParticipant::getUserId).toList());
        for (ChatParticipant p : active) {
            if (calledTeamOf(teamsOf.get(p.getUserId()), calledTeams) != null) {
                notifyAfterCommit(p.getUserId(), p.getUserName(), title, message, actorId);
            }
        }
    }

    private static String calledTeamOf(List<String> memberTeams, List<String> called) {
        if (memberTeams == null) {
            return null;
        }
        return called.stream().filter(memberTeams::contains).findFirst().orElse(null);
    }

    // ───────────── 맡기 · 전달 · 완료 · 되돌리기 · 업무 아님 ─────────────

    static final String CONFLICT_RACE = "방금 다른 사람이 먼저 바꿨어요. 다시 확인해 주세요";

    private record Ctx(ChatMessage message, ChatMessageTask task, ChatParticipant caller) {
    }

    private Ctx context(Long messageId, String callerId) {
        Ctx c = contextWithoutTask(messageId, callerId);
        ChatMessageTask task = tasks.findByMessageId(messageId)
                .orElseThrow(() -> new CustomException("업무가 있는 글이 아니에요", HttpStatus.NOT_FOUND));
        return new Ctx(c.message(), task, c.caller());
    }

    private Ctx contextWithoutTask(Long messageId, String callerId) {
        ChatMessage message = messages.findById(messageId)
                .orElseThrow(() -> new CustomException("메시지를 찾을 수 없습니다", HttpStatus.NOT_FOUND));
        resourceScopeGuard.requireSameCompany(message.getChatRoom().getCompany());
        ChatPersonRef ref = ChatPersonRef.of(callerId);
        ChatParticipant caller = participants
                .findActiveByRoomAndPerson(message.getChatRoom().getId(), ref.memberId(), ref.appUserId())
                .orElseThrow(() -> new CustomException("채팅방 참가자만 할 수 있어요", HttpStatus.FORBIDDEN));
        return new Ctx(message, null, caller);
    }

    // ── 역할: 요청한 사람(글쓴이)·담당자·완료한 사람·관리자·팀원 ──

    private static boolean isRequester(Ctx c) {
        ChatMessage m = c.message();
        ChatPersonRef sender = ChatPersonRef.of(m.getSenderMemberId(), m.getSenderAppUserId());
        ChatParticipant caller = c.caller();
        if (sender.refId() != null) {
            return sender.refId().equals(caller.getMemberId() != null ? caller.getMemberId() : caller.getAppUserId())
                    && java.util.Objects.equals(sender.type(), caller.getMemberId() != null ? "MEMBER" : "ADMIN");
        }
        return caller.getUserId().equals(m.getSenderId()); // 참조가 빈 옛 행
    }

    /** 담당자 — 채팅이 기억하는 한 명이거나, 업무진행도에서 담당자로 적힌 누구든 */
    private boolean isAssignee(Ctx c) {
        String me = c.caller().getUserId();
        return me.equals(c.task().getAssigneeId()) || assigneesOf(c.task()).containsKey(me);
    }

    /** 이 업무의 담당자들(id → 이름): 업무진행도 담당자 전부 + 채팅이 기억하는 담당자 */
    private Map<String, String> assigneesOf(ChatMessageTask task) {
        Map<String, String> result = new LinkedHashMap<>();
        if (task.getWorkTaskId() != null) {
            workTasks.findById(task.getWorkTaskId()).ifPresent(w ->
                    w.getAssignees().forEach(a -> result.put(a.getPersonId(), a.getPersonName())));
        }
        if (task.getAssigneeId() != null) {
            result.putIfAbsent(task.getAssigneeId(), task.getAssigneeName());
        }
        return result;
    }

    private static boolean isCompleter(Ctx c) {
        return c.caller().getUserId().equals(c.task().getCompletedById());
    }

    /** 관리자 계정이거나 ADMIN 역할 직원 — 업무진행도(WorkTaskAccess)와 같은 기준 */
    private boolean isAdmin(Ctx c) {
        if (c.caller().getAppUserId() != null) {
            return true;
        }
        return c.caller().getMemberId() != null && members.findById(c.caller().getMemberId())
                .map(m -> m.getRole() == Member.Role.ADMIN).orElse(false);
    }

    /** 지금 이 팀에 속해 있는가 (불린 팀 중 하나) */
    private boolean isTeamMember(Ctx c) {
        if (c.caller().getMemberId() == null) {
            return false;
        }
        List<String> mine = teamDirectory.teamsOfMember(c.caller().getMemberId());
        return c.task().teamList().stream().anyMatch(mine::contains);
    }

    /** 내가 할게요 */
    @Transactional
    public ChatMessage take(Long messageId, String callerId) {
        Ctx c = context(messageId, callerId);
        requireActionable(c.task());
        if (ChatMessageTask.ASSIGNED.equals(c.task().getStatus())) {
            if (isAssignee(c)) {
                return c.message(); // 이미 내가 맡았다 — 그대로
            }
            throw new CustomException(c.task().getAssigneeName() + "님이 이미 맡았어요", HttpStatus.CONFLICT);
        }
        assign(c, c.caller().getUserId(), c.caller().getUserName());
        notifyRequester(c, c.caller().getUserName() + " — 업무를 맡았어요");
        return c.message();
    }

    /** 전달 — 같은 방 참가자에게 맡긴다. 이름은 서버가 명단에서 찾는다. 이미 맡은 업무는 담당자·요청한 사람·관리자만 */
    @Transactional
    public ChatMessage assignTo(Long messageId, String callerId, String userId) {
        Ctx c = context(messageId, callerId);
        requireActionable(c.task());
        if (ChatMessageTask.ASSIGNED.equals(c.task().getStatus())
                && !(isAssignee(c) || isRequester(c) || isAdmin(c))) {
            throw new CustomException("담당자·요청한 사람·관리자만 전달할 수 있어요", HttpStatus.FORBIDDEN);
        }
        ChatPersonRef ref = ChatPersonRef.of(userId);
        ChatParticipant target = participants
                .findActiveByRoomAndPerson(c.message().getChatRoom().getId(), ref.memberId(), ref.appUserId())
                .orElseThrow(() -> new CustomException("이 방에 있는 사람에게만 전달할 수 있어요", HttpStatus.BAD_REQUEST));
        Map<String, String> previous = assigneesOf(c.task());
        assign(c, target.getUserId(), target.getUserName());

        String callerName = c.caller().getUserName();
        notifyAfterCommit(target.getUserId(), target.getUserName(),
                callerName + " — 업무를 맡겼어요", c.message(), c.caller().getUserId());
        // 전달은 담당을 통째로 넘기는 것 — 이전 담당자 모두에게 알린다(누른 사람·받은 사람 제외)
        previous.forEach((prevId, prevName) -> {
            if (!prevId.equals(target.getUserId())) {
                notifyAfterCommit(prevId, prevName,
                        callerName + " — 업무를 " + target.getUserName() + "님에게 넘겼어요", c.message(),
                        c.caller().getUserId());
            }
        });
        return c.message();
    }

    /** 완료 — 맡은 업무는 담당자·요청한 사람·관리자, 아직 아무도 안 맡았으면 요청한 사람·관리자·그 팀 사람(끝낸 사람이 담당자가 된다) */
    @Transactional
    public ChatMessage complete(Long messageId, String callerId) {
        Ctx c = context(messageId, callerId);
        if (c.task().isDone()) {
            return c.message(); // 이미 끝난 것 — 그대로
        }
        if (c.task().isDismissed()) {
            throw dismissedConflict();
        }
        boolean open = c.task().isOpen();
        boolean allowed = open ? (isRequester(c) || isAdmin(c) || isTeamMember(c))
                : (isAssignee(c) || isRequester(c) || isAdmin(c));
        if (!allowed) {
            throw new CustomException("담당자·요청한 사람·관리자만 완료할 수 있어요", HttpStatus.FORBIDDEN);
        }
        Map<String, String> assignees = open ? Map.of() : assigneesOf(c.task()); // 끝낸 사람이 곧 담당자면 따로 알릴 사람이 없다
        if (open) {
            assign(c, c.caller().getUserId(), c.caller().getUserName());
        }
        c.task().complete(c.caller().getUserId(), clip(c.caller().getUserName()), LocalDateTime.now(SEOUL));
        withWorkTask(c.task(), w -> {
            c.task().rememberProgressBeforeDone(w.getProgress());
            w.changeProgress(WorkTask.DONE);
        });
        save(c.task());

        String title = c.caller().getUserName() + " — 업무를 완료했어요";
        notifyRequester(c, title);
        String requesterId = c.message().getSenderId();
        assignees.forEach((id, name) -> {
            if (!id.equals(requesterId)) {
                notifyAfterCommit(id, name, title, c.message(), c.caller().getUserId());
            }
        });
        return c.message();
    }

    /** 완료 되돌리기 — 끝낸 사람·담당자·요청한 사람·관리자 */
    @Transactional
    public ChatMessage reopen(Long messageId, String callerId) {
        Ctx c = context(messageId, callerId);
        if (!c.task().isDone()) {
            return c.message();
        }
        if (!(isCompleter(c) || isAssignee(c) || isRequester(c) || isAdmin(c))) {
            throw new CustomException("완료한 사람·담당자·요청한 사람·관리자만 되돌릴 수 있어요", HttpStatus.FORBIDDEN);
        }
        Map<String, String> recipients = new LinkedHashMap<>(assigneesOf(c.task()));
        if (c.task().getCompletedById() != null) {
            recipients.putIfAbsent(c.task().getCompletedById(), c.task().getCompletedByName());
        }
        // 완료하기 전 수행도로 돌려놓는다(80%였으면 80%) — 모르면 0
        int restore = c.task().getProgressBeforeDone() == null ? 0 : c.task().getProgressBeforeDone();
        c.task().reopen();
        save(c.task());
        withWorkTask(c.task(), w -> w.changeProgress(restore));

        String title = c.caller().getUserName() + " — 업무 완료를 되돌렸어요";
        recipients.forEach((id, name) -> notifyAfterCommit(id, name, title, c.message(), c.caller().getUserId()));
        return c.message();
    }

    /** 업무 아님 — 아무도 안 맡은 업무만, 요청한 사람·관리자. 짝 업무는 지우고 글은 그대로 둔다 */
    @Transactional
    public ChatMessage dismiss(Long messageId, String callerId) {
        Ctx c = context(messageId, callerId);
        if (c.task().isDismissed()) {
            return c.message();
        }
        if (!(isRequester(c) || isAdmin(c))) {
            throw new CustomException("요청한 사람·관리자만 업무에서 뺄 수 있어요", HttpStatus.FORBIDDEN);
        }
        if (!c.task().isOpen()) {
            throw new CustomException("누가 맡은 업무는 뺄 수 없어요", HttpStatus.CONFLICT);
        }
        if (c.task().getWorkTaskId() != null) {
            workTasks.deleteById(c.task().getWorkTaskId());
        }
        c.task().dismiss();
        save(c.task());
        return c.message();
    }

    private void assign(Ctx c, String userId, String userName) {
        String name = clip(userName);
        c.task().assignTo(userId, name, clip(c.caller().getUserName()), LocalDateTime.now(SEOUL));
        save(c.task());
        withWorkTask(c.task(), w -> w.reconcileAssignees(Map.of(userId, name)));
    }

    /** 바로 내보내 동시에 누른 쪽의 버전 충돌을 여기서 잡는다 — 늦은 쪽은 409 */
    private void save(ChatMessageTask task) {
        try {
            tasks.saveAndFlush(task);
        } catch (ObjectOptimisticLockingFailureException e) {
            throw new CustomException(CONFLICT_RACE, HttpStatus.CONFLICT);
        }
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

    private static void requireActionable(ChatMessageTask task) {
        if (task.isDone()) {
            throw new CustomException("이미 끝난 업무예요. 되돌린 뒤에 맡겨 주세요", HttpStatus.CONFLICT);
        }
        if (task.isDismissed()) {
            throw dismissedConflict();
        }
    }

    private static CustomException dismissedConflict() {
        return new CustomException("업무에서 뺀 글이에요", HttpStatus.CONFLICT);
    }

    // ───────────── 업무진행도 → 채팅 ─────────────

    /**
     * 업무진행도에서 짝 업무를 고쳤다 — 채팅 업무가 따라간다.
     * 담당자(첫 번째)가 바뀌면 채팅 담당자도, 수행도가 100이 되면 완료, 100에서 내려오면 되돌리기.
     * 바뀐 게 있으면 커밋 뒤에 TASK_UPDATED가 방송된다.
     */
    @Transactional
    public void syncFromWorkTask(WorkTask work, boolean wasDone, String callerId, String callerName) {
        syncFromWorkTask(work, wasDone, null, callerId, callerName);
    }

    /** @param previousProgress 고치기 전 수행도 — 100이 될 때 '완료하기 직전 수행도'로 남긴다(모르면 null) */
    @Transactional
    public void syncFromWorkTask(WorkTask work, boolean wasDone, Integer previousProgress, String callerId,
                                 String callerName) {
        ChatMessageTask task = linkedTask(work);
        if (task == null || task.isDismissed()) {
            return;
        }
        boolean changed = false;
        LocalDateTime now = LocalDateTime.now(SEOUL);

        var first = work.getAssignees().stream().findFirst().orElse(null);
        // 채팅이 기억하는 담당자가 여전히 담당자 중 한 명이면 그대로 둔다(둘째 담당자가 맡았을 때 첫째로 뒤바뀌지 않게)
        if (first != null && !work.isAssignee(task.getAssigneeId())) {
            task.syncAssignee(first.getPersonId(), clip(first.getPersonName()), clip(callerName), now);
            changed = true;
        } else if (first == null && task.getAssigneeId() != null) {
            task.clearAssignee();
            changed = true;
        }
        if (work.isDone() && !task.isDone()) {
            task.complete(callerId, clip(callerName), now);
            task.rememberProgressBeforeDone(previousProgress);
            changed = true;
        } else if (!work.isDone() && wasDone && task.isDone()) {
            task.reopen();
            changed = true;
        }
        if (changed) {
            save(task);
        }
        // 담당자·수행도·기한·내용이 바뀐 것은 모두 채팅 띠에 보이므로 늘 알린다
        events.publishEvent(new ChatTaskChangedEvent(task.getMessageId()));
    }

    /** 업무진행도에서 짝 업무를 지웠다 — 채팅 업무는 '업무 아님'이 된다 (글과 단추는 사라지고 업무만 빠진다) */
    @Transactional
    public void dismissForDeletedWorkTask(WorkTask work) {
        ChatMessageTask task = linkedTask(work);
        if (task == null || task.isDismissed()) {
            return;
        }
        task.dismiss();
        save(task);
        events.publishEvent(new ChatTaskChangedEvent(task.getMessageId()));
    }

    private ChatMessageTask linkedTask(WorkTask work) {
        if (work.getSourceChatMessageId() == null) {
            return null;
        }
        return tasks.findByMessageId(work.getSourceChatMessageId()).orElse(null);
    }

    // ───────────── 알림 ─────────────

    /**
     * 글 알림에서 '팀 호출'로 알릴 사람 — 이 글이 부른(방에 있는) 팀에 속한 참가자 → 알림 제목 뒷부분.
     * 업무 없이 부른 글은 "요양팀을 호출했어요", 업무로 올린 글은 "요양팀에 업무를 올렸어요".
     * 업무 여부와 상관없이 글의 팀 멘션만 본다.
     */
    @Transactional(readOnly = true)
    public Map<String, String> calledTeamsFor(Long messageId, Collection<String> userIds) {
        ChatMessage message = messages.findById(messageId).orElse(null);
        if (message == null || message.getType() != ChatMessage.MessageType.TEXT
                || Boolean.TRUE.equals(message.getIsDeleted())) {
            return Map.of();
        }
        List<String> called = currentMentions(message);
        if (called.isEmpty()) {
            return Map.of();
        }
        ChatMessageTask task = tasks.findByMessageId(messageId).orElse(null);
        boolean asTask = task != null && !task.isDismissed();
        Map<String, String> result = new HashMap<>();
        teamsByUserId(message.getChatRoom().getCompany().getId(), userIds).forEach((userId, teams) -> {
            String team = calledTeamOf(teams, called);
            if (team != null) {
                result.put(userId, asTask ? team + "에 업무를 올렸어요" : withObjectParticle(team) + " 호출했어요");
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

    /** 요청한 사람(글쓴이)에게 — 본인이면 보내지 않는다 */
    private void notifyRequester(Ctx c, String title) {
        String senderId = c.message().getSenderId();
        if (senderId != null) {
            notifyAfterCommit(senderId, c.message().getSenderName(), title, c.message(), c.caller().getUserId());
        }
    }

    /** 받는 사람이 없거나 행동한 본인이면 보내지 않는다 */
    private void notifyAfterCommit(String userId, String userName, String title, ChatMessage message, String actorId) {
        if (userId == null || userId.equals(actorId)) {
            return;
        }
        if (!isInRoom(userId, message)) {
            notifyAsWorkTask(userId, userName, title, message);
            return;
        }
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

    /** 업무진행도에서 담당자가 된 사람은 채팅방에 없을 수 있다 */
    private boolean isInRoom(String userId, ChatMessage message) {
        ChatPersonRef ref = ChatPersonRef.of(userId);
        return participants.findActiveByRoomAndPerson(message.getChatRoom().getId(), ref.memberId(), ref.appUserId())
                .isPresent();
    }

    /** 방에 없는 사람에게는 채팅 알림 대신 업무진행도 알림 — 눌러도 들어갈 수 없는 방을 열지 않게 */
    private void notifyAsWorkTask(String userId, String userName, String title, ChatMessage message) {
        Long workId = tasks.findByMessageId(message.getId()).map(ChatMessageTask::getWorkTaskId).orElse(null);
        if (workId == null) {
            return;
        }
        workNotifier.sendAfterCommit(List.of(new WorkTaskNotifier.Message(userId, userName, title,
                PushPreview.of(message.getDisplayContent()), workId)));
    }

    /** 업무진행도 항목의 '채팅에서 보기' — 방 이름과, 보는 사람이 그 방 참가자인지 */
    public record SourceRoom(String name, boolean canOpen) {
    }

    @Transactional(readOnly = true)
    public Map<Long, SourceRoom> sourceRooms(Collection<Long> roomIds, String callerId) {
        Map<Long, SourceRoom> result = new HashMap<>();
        ChatPersonRef ref = ChatPersonRef.of(callerId);
        for (Long roomId : new LinkedHashSet<>(roomIds)) {
            rooms.findById(roomId).ifPresent(room -> result.put(roomId, new SourceRoom(room.getName(),
                    participants.findActiveByRoomAndPerson(roomId, ref.memberId(), ref.appUserId()).isPresent())));
        }
        return result;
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

        Map<String, List<String>> teamOf =
                teamsByUserId(companyId, active.stream().map(ChatParticipant::getUserId).toList());
        Map<Long, Member> memberById = new HashMap<>();
        members.findAllById(active.stream().map(ChatParticipant::getMemberId).filter(java.util.Objects::nonNull).toList())
                .forEach(m -> memberById.put(m.getId(), m));

        // 여러 팀에 든 사람은 각 팀에 한 번씩 나온다
        Map<String, List<MentionTargetsDto.Member>> byTeam = new LinkedHashMap<>();
        for (ChatParticipant p : active) {
            Member m = p.getMemberId() == null ? null : memberById.get(p.getMemberId());
            for (String team : teamOf.getOrDefault(p.getUserId(), List.of())) {
                byTeam.computeIfAbsent(team, k -> new ArrayList<>()).add(new MentionTargetsDto.Member(
                        p.getUserId(), p.getUserName(), m == null ? null : MemberTeams.positionName(m)));
            }
        }
        // 팀 순서는 기관이 정한 순서 — 방에 사람이 있는 팀만
        List<MentionTargetsDto.Team> teams = new ArrayList<>();
        for (var team : teamDirectory.snapshot(companyId).teams()) {
            List<MentionTargetsDto.Member> inRoom = byTeam.get(team.getName());
            if (inRoom != null) {
                teams.add(new MentionTargetsDto.Team(team.getName(), inRoom));
            }
        }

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
