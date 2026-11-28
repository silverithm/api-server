package com.silverithm.vehicleplacementsystem.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.silverithm.vehicleplacementsystem.config.BillingKeyEncryptionConfig;
import com.silverithm.vehicleplacementsystem.config.PiiEncryptionConfig;
import com.silverithm.vehicleplacementsystem.config.ThreadConfig.ChatNotificationExecutor;
import com.silverithm.vehicleplacementsystem.config.querydsl.QuerydslConfiguration;
import com.silverithm.vehicleplacementsystem.dto.ChatMessageCreateRequest;
import com.silverithm.vehicleplacementsystem.dto.ChatMessageDTO;
import com.silverithm.vehicleplacementsystem.dto.ChatWebSocketMessage;
import com.silverithm.vehicleplacementsystem.dto.FCMNotificationRequestDTO;
import com.silverithm.vehicleplacementsystem.dto.MentionTargetsDto;
import com.silverithm.vehicleplacementsystem.entity.ChatMessageTask;
import com.silverithm.vehicleplacementsystem.entity.ChatParticipant;
import com.silverithm.vehicleplacementsystem.entity.ChatRoom;
import com.silverithm.vehicleplacementsystem.entity.Company;
import com.silverithm.vehicleplacementsystem.entity.ElderCareProfile;
import com.silverithm.vehicleplacementsystem.entity.Elderly;
import com.silverithm.vehicleplacementsystem.entity.EncryptedPiiConverter;
import com.silverithm.vehicleplacementsystem.entity.Member;
import com.silverithm.vehicleplacementsystem.entity.WorkTask;
import com.silverithm.vehicleplacementsystem.exception.CustomException;
import com.silverithm.vehicleplacementsystem.repository.*;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 팀을 부른 채팅 글 → 업무 (맡기·전달·완료·되돌리기), 알림, 멘션 대상.
 * 저장기의 트랜잭션이 실제로 커밋돼야 '커밋 뒤 방송·알림'을 볼 수 있어 테스트 트랜잭션을 쓰지 않는다.
 */
@DataJpaTest
@Import({QuerydslConfiguration.class, BillingKeyEncryptionConfig.class, PiiEncryptionConfig.class,
        EncryptedPiiConverter.class, ChatMessageWriter.class, ChatTaskService.class, WorkTaskPeople.class,
        ChatTeamTaskTest.Cfg.class})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.ANY)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@TestPropertySource(properties = {
        "spring.profiles.active=test",
        "billing.encryption.key=dGVzdC1vbmx5LWtleS1mb3ItamVwYS1zbGljZS10ZXN0cw==",
        "pii.encryption.key=dGVzdC1vbmx5LXBpaS1rZXktZm9yLWpwYS1zbGljZS10ZXN0",
        "spring.flyway.enabled=false",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.datasource.url=jdbc:h2:mem:chatteamtask;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "logging.level.org.hibernate.SQL=WARN"
})
class ChatTeamTaskTest {

    /** 알림 실행기를 그 자리에서 돌려 결과를 바로 본다 */
    @TestConfiguration
    static class Cfg {
        @Bean
        ChatNotificationExecutor chatNotificationExecutor() {
            return new ChatNotificationExecutor() {
                @Override
                public void execute(Runnable task) {
                    task.run();
                }
            };
        }
    }

    @MockBean NotificationService notificationService;
    @MockBean ResourceScopeGuard resourceScopeGuard;

    @Autowired ChatRoomRepository chatRoomRepository;
    @Autowired ChatParticipantRepository chatParticipantRepository;
    @Autowired ChatMessageRepository chatMessageRepository;
    @Autowired ChatMessageReadRepository chatMessageReadRepository;
    @Autowired ChatMessageReactionRepository chatMessageReactionRepository;
    @Autowired ChatMessageTaskRepository taskRepository;
    @Autowired WorkTaskRepository workTaskRepository;
    @Autowired CompanyRepository companyRepository;
    @Autowired MemberRepository memberRepository;
    @Autowired UserRepository userRepository;
    @Autowired ElderRepository elderRepository;
    @Autowired ChatMessageWriter writer;
    @Autowired ChatTaskService taskService;
    @Autowired PlatformTransactionManager txManager;

    SimpMessagingTemplate messagingTemplate;
    ChatService chatService;
    Long roomId;
    Long companyId;
    Map<String, String> id = new HashMap<>(); // 이름 → 채팅 식별자

    @BeforeEach
    void setUp() {
        messagingTemplate = mock(SimpMessagingTemplate.class);
        chatService = new ChatService(
                chatRoomRepository, chatParticipantRepository, chatMessageRepository,
                chatMessageReadRepository, chatMessageReactionRepository, companyRepository,
                memberRepository, userRepository, messagingTemplate, notificationService,
                resourceScopeGuard, (ChatNotificationExecutor) ReflectionTestUtils.getField(taskService, "notificationExecutor"),
                new ChatReadRecorder(chatMessageReadRepository, txManager),
                writer, ChatTestSupport.metrics());
        ReflectionTestUtils.setField(chatService, "chatTaskService", taskService);

        new TransactionTemplate(txManager).executeWithoutResult(s -> {
            chatMessageReadRepository.deleteAll();
            taskRepository.deleteAll();
            workTaskRepository.deleteAll();
            chatMessageRepository.deleteAll();
            chatParticipantRepository.deleteAll();
            chatRoomRepository.deleteAll();
            elderRepository.deleteAll();
            memberRepository.deleteAll();
            companyRepository.deleteAll();

            Company company = companyRepository.save(Company.of("숲속", "진주", null));
            companyId = company.getId();
            ChatRoom room = chatRoomRepository.save(ChatRoom.builder().name("전체방").company(company)
                    .createdBy("x").createdByName("x").status(ChatRoom.ChatRoomStatus.ACTIVE).build());
            roomId = room.getId();
            // 방에 있는 사람: 사무팀 1, 요양팀 2, 지원팀 1, 팀 없음 1. 간호사는 회사에 있지만 이 방에는 없다.
            join(room, company, "김사무", "사무원", null, true);
            join(room, company, "박요양", "요양보호사", null, true);
            join(room, company, "최팀장", "요양팀장", null, true);
            join(room, company, "정조리", "조리원", null, true);
            join(room, company, "한대표", "대표", null, true);
            join(room, company, "윤야간", "요양보호사", "야간팀", true); // 부서가 직책을 이긴다
            join(room, company, "이간호", "간호사", null, false);
            elderRepository.save(new Elderly("김복순", false, company));
            elderRepository.save(new Elderly("가나다", false, company));
        });
    }

    private void join(ChatRoom room, Company company, String name, String position, String department, boolean inRoom) {
        Member m = Member.builder().name(name).username(name).password("pw").email(name + "@t.test")
                .role(Member.Role.CAREGIVER).status(Member.MemberStatus.ACTIVE).position(position)
                .department(department).company(company).build();
        ReflectionTestUtils.setField(m, "createdAt", LocalDateTime.now());
        m = memberRepository.save(m);
        id.put(name, String.valueOf(m.getId()));
        if (inRoom) {
            chatParticipantRepository.save(ChatParticipant.builder().chatRoom(room).userId(String.valueOf(m.getId()))
                    .memberId(m.getId()).userName(name).isActive(true).build());
        }
    }

    private ChatMessageDTO send(String sender, String content) {
        return chatService.sendMessage(roomId, ChatMessageCreateRequest.builder().senderId(id.get(sender))
                .senderName(sender).type("TEXT").content(content).clientMessageId("c-" + System.nanoTime()).build());
    }

    private List<FCMNotificationRequestDTO> pushes() {
        ArgumentCaptor<FCMNotificationRequestDTO> cap = ArgumentCaptor.forClass(FCMNotificationRequestDTO.class);
        verify(notificationService, org.mockito.Mockito.atLeast(0)).sendAndSaveNotification(cap.capture());
        return new ArrayList<>(cap.getAllValues());
    }

    private FCMNotificationRequestDTO pushTo(String name) {
        return pushes().stream().filter(p -> id.get(name).equals(p.getRecipientUserId())).findFirst().orElse(null);
    }

    private WorkTask onlyWorkTask() {
        return new TransactionTemplate(txManager).execute(s -> {
            List<WorkTask> all = workTaskRepository.findAll();
            assertThat(all).hasSize(1);
            all.get(0).getAssignees().size(); // 지연 컬렉션을 트랜잭션 안에서 읽어 둔다
            return all.get(0);
        });
    }

    // ───────────── 순수 규칙 ─────────────

    @Test
    @DisplayName("@팀 뒤에 글자가 이어지면 다른 말 — @사무팀장은 사무팀을 부른 게 아니다. 방에 없는 팀은 무시")
    void tokenBoundaryAndPresence() {
        assertThat(ChatTaskService.mentionedTeams("@사무팀장 오세요", List.of("사무팀"))).isEmpty();
        assertThat(ChatTaskService.mentionedTeams("@사무팀 오세요", List.of("사무팀"))).containsExactly("사무팀");
        assertThat(ChatTaskService.mentionedTeams("@사무팀, @요양팀!", List.of("요양팀", "사무팀")))
                .containsExactly("사무팀", "요양팀"); // 글에 나온 순서
        assertThat(ChatTaskService.mentionedTeams("@간호팀 부탁", List.of("요양팀"))).isEmpty();
        assertThat(ChatTaskService.mentionedTeams("메일 a@사무팀3", List.of("사무팀"))).isEmpty();
        assertThat(ChatTaskService.withObjectParticle("요양팀")).isEqualTo("요양팀을");
        assertThat(ChatTaskService.withObjectParticle("야간조")).isEqualTo("야간조를");
    }

    // ───────────── 만들기 ─────────────

    @Test
    @DisplayName("팀을 부르면 업무가 생기고 — 방송되는 글과 돌려주는 글에 task가 실린다")
    void teamMentionCreatesTask() {
        ChatMessageDTO dto = send("김사무", "@요양팀 오늘 목욕 순서 확인 부탁해요 @김복순");

        assertThat(dto.getTask()).isNotNull();
        assertThat(dto.getTask().status()).isEqualTo("OPEN");
        assertThat(dto.getTask().teams()).containsExactly("요양팀");
        assertThat(dto.getTask().assigneeId()).isNull();

        ArgumentCaptor<Object> payload = ArgumentCaptor.forClass(Object.class);
        verify(messagingTemplate).convertAndSend(eq("/topic/chat/" + roomId), payload.capture());
        ChatWebSocketMessage ws = (ChatWebSocketMessage) payload.getValue();
        assertThat(ws.getType()).isEqualTo("MESSAGE");
        assertThat(ws.getMessage().getTask().teams()).containsExactly("요양팀");

        WorkTask work = onlyWorkTask();
        assertThat(work.getContent()).isEqualTo("[요양팀] @요양팀 오늘 목욕 순서 확인 부탁해요 @김복순");
        assertThat(work.getProgress()).isZero();
        assertThat(work.getCreatedById()).isEqualTo(id.get("김사무"));
        assertThat(work.getCreatedByName()).isEqualTo("김사무");
        assertThat(work.getSourceChatRoomId()).isEqualTo(roomId);
        assertThat(work.getSourceChatMessageId()).isEqualTo(dto.getId());
        assertThat(work.getAssignees()).isEmpty();
    }

    @Test
    @DisplayName("긴 글은 업무 내용에 200자까지만 — 부서가 있으면 직책 대신 그 팀으로 불린다")
    void longContentAndDepartmentTeam() {
        String longText = "@야간팀 " + "가".repeat(400);
        send("김사무", longText);
        assertThat(onlyWorkTask().getContent()).hasSize("[야간팀] ".length() + 200);
    }

    @Test
    @DisplayName("방에 없는 팀·팀 이름이 없는 글·사진은 업무가 생기지 않는다")
    void noTaskCases() {
        assertThat(send("김사무", "@간호팀 약 확인").getTask()).isNull();   // 간호사는 이 방에 없다
        assertThat(send("김사무", "그냥 인사").getTask()).isNull();
        assertThat(send("김사무", "@사무팀장님 확인").getTask()).isNull();
        ChatMessageDTO image = chatService.sendMessage(roomId, ChatMessageCreateRequest.builder()
                .senderId(id.get("김사무")).senderName("김사무").type("IMAGE").content("@요양팀").fileUrl("x.png")
                .clientMessageId("img").build());
        assertThat(image.getTask()).isNull();
        assertThat(workTaskRepository.count()).isZero();
        assertThat(taskRepository.count()).isZero();
    }

    @Test
    @DisplayName("업무진행도의 생성 알림(WORK_TASK)은 나가지 않는다 — 채팅 알림만")
    void noWorkTaskCreatePush() {
        send("김사무", "@요양팀 확인");
        assertThat(pushes()).isNotEmpty().allSatisfy(p -> assertThat(p.getType()).isEqualTo("CHAT"));
    }

    // ───────────── 알림 ─────────────

    @Test
    @DisplayName("팀원에게는 '요양팀을 호출했어요', 나머지는 평소 알림 — 같은 사람에게 둘이 가지 않는다")
    void teamCallNotificationsNoDuplicates() {
        send("김사무", "@요양팀 목욕 순서 확인");

        List<FCMNotificationRequestDTO> all = pushes();
        // 보낸 사람 빼고 5명, 각자 정확히 한 번
        assertThat(all).hasSize(5);
        assertThat(all.stream().map(FCMNotificationRequestDTO::getRecipientUserId).distinct()).hasSize(5);
        assertThat(pushTo("김사무")).isNull();
        for (String teamMember : List.of("박요양", "최팀장")) {
            FCMNotificationRequestDTO p = pushTo(teamMember);
            assertThat(p.getTitle()).endsWith("— 요양팀을 호출했어요").startsWith("김사무");
            assertThat(p.getType()).isEqualTo("CHAT");
            assertThat(p.getRelatedEntityType()).isEqualTo("chatRoom");
            assertThat(p.getRelatedEntityId()).isEqualTo(roomId);
        }
        assertThat(pushTo("정조리").getTitle()).doesNotContain("호출");
        assertThat(pushTo("한대표").getTitle()).doesNotContain("호출");
        assertThat(pushTo("윤야간").getTitle()).doesNotContain("호출"); // 부서가 야간팀이라 요양팀이 아니다
    }

    @Test
    @DisplayName("이름으로도 불리고 팀으로도 불린 사람은 '나를 호출했어요' 한 번")
    void personalMentionWinsOverTeam() {
        send("김사무", "@요양팀 @박요양 님 먼저 봐주세요");
        List<FCMNotificationRequestDTO> toPark = pushes().stream()
                .filter(p -> id.get("박요양").equals(p.getRecipientUserId())).toList();
        assertThat(toPark).hasSize(1);
        assertThat(toPark.get(0).getTitle()).endsWith("— 나를 호출했어요");
        assertThat(pushTo("최팀장").getTitle()).endsWith("— 요양팀을 호출했어요");
    }

    // ───────────── 맡기 · 전달 · 완료 · 되돌리기 ─────────────

    @Test
    @DisplayName("내가 할게요 → 담당자가 되고 업무진행도 담당자도 따라온다, TASK_UPDATED가 방송된다")
    void take() {
        ChatMessageDTO sent = send("김사무", "@요양팀 목욕 확인");
        ChatMessageDTO taken = chatService.changeTask(sent.getId(), "take", id.get("박요양"), null);

        assertThat(taken.getTask().status()).isEqualTo("ASSIGNED");
        assertThat(taken.getTask().assigneeId()).isEqualTo(id.get("박요양"));
        assertThat(taken.getTask().assigneeName()).isEqualTo("박요양");
        assertThat(taken.getTask().assignedByName()).isEqualTo("박요양");
        assertThat(taken.getTask().assignedAt()).isNotNull();
        assertThat(onlyWorkTask().getAssignees()).extracting("personId").containsExactly(id.get("박요양"));

        ArgumentCaptor<Object> payload = ArgumentCaptor.forClass(Object.class);
        verify(messagingTemplate, atLeastOnce()).convertAndSend(eq("/topic/chat/" + roomId), payload.capture());
        ChatWebSocketMessage last = (ChatWebSocketMessage) payload.getAllValues().get(payload.getAllValues().size() - 1);
        assertThat(last.getType()).isEqualTo("TASK_UPDATED");
        assertThat(last.getRoomId()).isEqualTo(roomId);
        assertThat(last.getMessage().getId()).isEqualTo(sent.getId());
        assertThat(last.getMessage().getTask().status()).isEqualTo("ASSIGNED");

        // 같은 사람이 또 눌러도 괜찮지만, 다른 사람이 가로채지는 못한다
        chatService.changeTask(sent.getId(), "take", id.get("박요양"), null);
        assertThatThrownBy(() -> chatService.changeTask(sent.getId(), "take", id.get("최팀장"), null))
                .isInstanceOf(CustomException.class).hasMessageContaining("박요양");
    }

    @Test
    @DisplayName("전달 — 방 참가자에게만, 이름은 서버가 찾고, 받은 사람에게 '업무를 맡겼어요' 알림")
    void assign() {
        ChatMessageDTO sent = send("김사무", "@요양팀 목욕 확인");
        org.mockito.Mockito.clearInvocations(notificationService);

        ChatMessageDTO assigned = chatService.changeTask(sent.getId(), "assign", id.get("박요양"), id.get("최팀장"));
        assertThat(assigned.getTask().assigneeId()).isEqualTo(id.get("최팀장"));
        assertThat(assigned.getTask().assigneeName()).isEqualTo("최팀장");
        assertThat(assigned.getTask().assignedByName()).isEqualTo("박요양");
        assertThat(onlyWorkTask().getAssignees()).extracting("personId").containsExactly(id.get("최팀장"));

        assertThat(pushes()).hasSize(1);
        FCMNotificationRequestDTO push = pushTo("최팀장");
        assertThat(push.getTitle()).isEqualTo("박요양 — 업무를 맡겼어요");
        assertThat(push.getType()).isEqualTo("CHAT");
        assertThat(push.getRelatedEntityType()).isEqualTo("chatRoom");
        assertThat(push.getMessage()).contains("목욕 확인");

        // 다시 전달하면 담당자가 바뀐다(업무진행도도 한 명만 남는다)
        chatService.changeTask(sent.getId(), "assign", id.get("박요양"), id.get("정조리"));
        assertThat(onlyWorkTask().getAssignees()).extracting("personId").containsExactly(id.get("정조리"));

        // 방에 없는 사람에게는 전달할 수 없다
        assertThatThrownBy(() -> chatService.changeTask(sent.getId(), "assign", id.get("박요양"), id.get("이간호")))
                .isInstanceOf(CustomException.class);
        // 나에게 전달하면 알림은 없다
        org.mockito.Mockito.clearInvocations(notificationService);
        chatService.changeTask(sent.getId(), "assign", id.get("박요양"), id.get("박요양"));
        assertThat(pushes()).isEmpty();
    }

    @Test
    @DisplayName("완료 → DONE, 수행도 100·완료 시각, 처음 보낸 사람에게 알림. 보낸 사람이 직접 끝내면 알림 없음")
    void completeAndReopen() {
        ChatMessageDTO sent = send("김사무", "@요양팀 목욕 확인");
        chatService.changeTask(sent.getId(), "take", id.get("박요양"), null);
        org.mockito.Mockito.clearInvocations(notificationService);

        ChatMessageDTO done = chatService.changeTask(sent.getId(), "complete", id.get("박요양"), null);
        assertThat(done.getTask().status()).isEqualTo("DONE");
        assertThat(done.getTask().completedById()).isEqualTo(id.get("박요양"));
        assertThat(done.getTask().completedByName()).isEqualTo("박요양");
        assertThat(done.getTask().completedAt()).isNotNull();
        WorkTask work = onlyWorkTask();
        assertThat(work.getProgress()).isEqualTo(100);
        assertThat(work.getCompletedAt()).isNotNull();
        assertThat(pushes()).hasSize(1);
        assertThat(pushTo("김사무").getTitle()).isEqualTo("박요양 — 업무를 완료했어요");

        // 끝난 업무에 맡기려면 먼저 되돌려야 한다
        assertThatThrownBy(() -> chatService.changeTask(sent.getId(), "take", id.get("최팀장"), null))
                .isInstanceOf(CustomException.class);

        ChatMessageDTO reopened = chatService.changeTask(sent.getId(), "reopen", id.get("박요양"), null);
        assertThat(reopened.getTask().status()).isEqualTo("ASSIGNED"); // 담당자가 있으면 ASSIGNED
        assertThat(reopened.getTask().completedAt()).isNull();
        assertThat(reopened.getTask().completedById()).isNull();
        WorkTask back = onlyWorkTask();
        assertThat(back.getProgress()).isZero();
        assertThat(back.getCompletedAt()).isNull();

        // 보낸 사람이 직접 끝내면 알림이 없다
        org.mockito.Mockito.clearInvocations(notificationService);
        chatService.changeTask(sent.getId(), "complete", id.get("김사무"), null);
        assertThat(pushes()).isEmpty();
    }

    @Test
    @DisplayName("담당자 없이 끝냈다 되돌리면 OPEN")
    void reopenWithoutAssigneeIsOpen() {
        ChatMessageDTO sent = send("김사무", "@요양팀 목욕 확인");
        chatService.changeTask(sent.getId(), "complete", id.get("최팀장"), null);
        assertThat(chatService.changeTask(sent.getId(), "reopen", id.get("최팀장"), null).getTask().status())
                .isEqualTo("OPEN");
    }

    @Test
    @DisplayName("방 참가자가 아니면 403, 업무가 없는 글은 404, 알 수 없는 동작은 400")
    void guards() {
        ChatMessageDTO sent = send("김사무", "@요양팀 목욕 확인");
        ChatMessageDTO plain = send("김사무", "그냥 인사");
        assertThatThrownBy(() -> chatService.changeTask(sent.getId(), "take", id.get("이간호"), null))
                .isInstanceOfSatisfying(CustomException.class,
                        e -> assertThat(e.getHttpStatus().value()).isEqualTo(403));
        assertThatThrownBy(() -> chatService.changeTask(plain.getId(), "take", id.get("박요양"), null))
                .isInstanceOfSatisfying(CustomException.class,
                        e -> assertThat(e.getHttpStatus().value()).isEqualTo(404));
        assertThatThrownBy(() -> chatService.changeTask(sent.getId(), "explode", id.get("박요양"), null))
                .isInstanceOfSatisfying(CustomException.class,
                        e -> assertThat(e.getHttpStatus().value()).isEqualTo(400));
    }

    @Test
    @DisplayName("글을 지우면 업무와 업무진행도의 짝 업무도 사라진다")
    void deleteMessageRemovesTask() {
        ChatMessageDTO sent = send("김사무", "@요양팀 목욕 확인");
        assertThat(workTaskRepository.count()).isEqualTo(1);

        // 실서비스에서는 ChatService.deleteMessage가 @Transactional이다 — 직접 조립한 객체라 트랜잭션을 씌운다
        new TransactionTemplate(txManager).executeWithoutResult(
                s -> chatService.deleteMessage(roomId, sent.getId(), id.get("김사무")));

        assertThat(taskRepository.count()).isZero();
        assertThat(workTaskRepository.count()).isZero();
        assertThat(chatMessageRepository.findById(sent.getId()).orElseThrow().getIsDeleted()).isTrue();
    }

    @Test
    @DisplayName("방을 지우면 그 방의 업무와 업무진행도의 짝 업무도 사라진다 — 다른 방 업무는 남는다")
    void deleteRoomRemovesTasks() {
        send("김사무", "@요양팀 목욕 확인");
        send("김사무", "@사무팀 서류");
        Long otherRoomId = new TransactionTemplate(txManager).execute(s -> {
            Company company = companyRepository.findById(companyId).orElseThrow();
            ChatRoom other = chatRoomRepository.save(ChatRoom.builder().name("다른방").company(company)
                    .createdBy("x").createdByName("x").status(ChatRoom.ChatRoomStatus.ACTIVE).build());
            chatParticipantRepository.save(ChatParticipant.builder().chatRoom(other).userId(id.get("김사무"))
                    .memberId(Long.valueOf(id.get("김사무"))).userName("김사무").isActive(true).build());
            chatParticipantRepository.save(ChatParticipant.builder().chatRoom(other).userId(id.get("박요양"))
                    .memberId(Long.valueOf(id.get("박요양"))).userName("박요양").isActive(true).build());
            return other.getId();
        });
        chatService.sendMessage(otherRoomId, ChatMessageCreateRequest.builder().senderId(id.get("김사무"))
                .senderName("김사무").type("TEXT").content("@요양팀 다른 방").clientMessageId("o1").build());
        assertThat(taskRepository.count()).isEqualTo(3);

        // 방 삭제는 관리자만 — 사용자 이름으로 관리자임을 확인한다
        new TransactionTemplate(txManager).executeWithoutResult(s -> {
            Member admin = Member.builder().name("원장").username("admin-user").password("pw").email("adm@t.test")
                    .role(Member.Role.ADMIN).status(Member.MemberStatus.ACTIVE)
                    .company(companyRepository.findById(companyId).orElseThrow()).build();
            ReflectionTestUtils.setField(admin, "createdAt", LocalDateTime.now());
            memberRepository.save(admin);
        });
        new TransactionTemplate(txManager).executeWithoutResult(
                s -> chatService.deleteChatRoom(roomId, "admin-user"));

        assertThat(taskRepository.findAll()).hasSize(1).allSatisfy(t -> assertThat(t.getRoomId()).isEqualTo(otherRoomId));
        assertThat(workTaskRepository.count()).isEqualTo(1);
    }

    // ───────────── 목록·검색에도 task ─────────────

    @Test
    @DisplayName("메시지 목록과 검색에도 task가 실린다 — 업무 없는 글은 null")
    void historyCarriesTask() {
        ChatMessageDTO withTask = send("김사무", "@요양팀 목욕 확인");
        ChatMessageDTO plain = send("김사무", "목욕 인사");
        chatService.changeTask(withTask.getId(), "take", id.get("박요양"), null);

        List<ChatMessageDTO> history = chatService.getMessages(roomId, 0, 20, id.get("김사무"));
        assertThat(history).hasSize(2);
        assertThat(history.stream().filter(m -> m.getId().equals(withTask.getId())).findFirst().orElseThrow()
                .getTask().status()).isEqualTo("ASSIGNED");
        assertThat(history.stream().filter(m -> m.getId().equals(plain.getId())).findFirst().orElseThrow()
                .getTask()).isNull();

        List<ChatMessageDTO> found = chatService.searchMessages(roomId, "목욕 확인");
        assertThat(found).hasSize(1);
        assertThat(found.get(0).getTask().assigneeName()).isEqualTo("박요양");

        var around = chatService.getMessagesAround(roomId, withTask.getId(), 10, id.get("김사무"));
        assertThat(around.getMessages().stream().filter(m -> m.getId().equals(withTask.getId())).findFirst().orElseThrow()
                .getTask()).isNotNull();
    }

    // ───────────── 멘션 대상 ─────────────

    @Test
    @DisplayName("멘션 대상 — 방에 있는 팀만(사무→요양→지원, 그 뒤 직접 쓴 팀), 팀 없는 사람은 빠지고, 어르신은 가나다순")
    void mentionTargets() {
        MentionTargetsDto targets = chatService.mentionTargets(roomId, id.get("김사무"));

        assertThat(targets.teams()).extracting("name").containsExactly("사무팀", "요양팀", "지원팀", "야간팀");
        MentionTargetsDto.Team care = targets.teams().get(1);
        assertThat(care.members()).extracting("name").containsExactly("박요양", "최팀장");
        assertThat(care.members().get(0).userId()).isEqualTo(id.get("박요양"));
        assertThat(care.members().get(0).position()).isEqualTo("요양보호사");
        assertThat(targets.teams().stream().flatMap(t -> t.members().stream()).map(MentionTargetsDto.Member::name))
                .doesNotContain("한대표", "이간호");
        assertThat(targets.elders()).extracting("name").containsExactly("가나다", "김복순");

        assertThatThrownBy(() -> chatService.mentionTargets(roomId, id.get("이간호")))
                .isInstanceOfSatisfying(CustomException.class,
                        e -> assertThat(e.getHttpStatus().value()).isEqualTo(403));
    }

    // ───────────── JSON ─────────────

    @Test
    @DisplayName("JSON 필드 이름이 약속과 같다")
    void jsonFieldNames() throws Exception {
        ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
        ChatMessageDTO sent = send("김사무", "@요양팀 목욕 확인");
        ChatMessageDTO taken = chatService.changeTask(sent.getId(), "take", id.get("박요양"), null);

        JsonNode msg = mapper.readTree(mapper.writeValueAsString(taken));
        assertThat(msg.get("task").fieldNames()).toIterable().containsExactlyInAnyOrder(
                "id", "teams", "status", "assigneeId", "assigneeName", "assignedByName", "assignedAt",
                "completedById", "completedByName", "completedAt");
        assertThat(msg.get("task").get("teams").get(0).asText()).isEqualTo("요양팀");
        assertThat(mapper.readTree(mapper.writeValueAsString(send("김사무", "인사"))).get("task").isNull()).isTrue();

        JsonNode event = mapper.readTree(mapper.writeValueAsString(ChatWebSocketMessage.taskUpdatedEvent(roomId, taken)));
        assertThat(event.get("type").asText()).isEqualTo("TASK_UPDATED");
        assertThat(event.get("roomId").asLong()).isEqualTo(roomId);
        assertThat(event.get("message").get("id").asLong()).isEqualTo(sent.getId());

        JsonNode targets = mapper.readTree(mapper.writeValueAsString(chatService.mentionTargets(roomId, id.get("김사무"))));
        assertThat(targets.fieldNames()).toIterable().containsExactlyInAnyOrder("teams", "elders");
        assertThat(targets.get("teams").get(0).fieldNames()).toIterable().containsExactlyInAnyOrder("name", "members");
        assertThat(targets.get("teams").get(0).get("members").get(0).fieldNames()).toIterable()
                .containsExactlyInAnyOrder("userId", "name", "position");
        assertThat(targets.get("elders").get(0).fieldNames()).toIterable().containsExactlyInAnyOrder("id", "name");
    }

    @Test
    @DisplayName("업무진행도 DTO에 채팅 출처가 실린다")
    void workTaskViewCarriesSource() throws Exception {
        ChatMessageDTO sent = send("김사무", "@요양팀 목욕 확인");
        WorkTask work = onlyWorkTask();
        var view = new com.silverithm.vehicleplacementsystem.dto.WorkTaskDto.View(work.getId(), work.getContent(),
                work.getImportance(), work.getProgress(), null, List.of(), null, null, null, null, true, true,
                work.getSourceChatRoomId(), work.getSourceChatMessageId());
        JsonNode json = new ObjectMapper().registerModule(new JavaTimeModule())
                .readTree(new ObjectMapper().registerModule(new JavaTimeModule()).writeValueAsString(view));
        assertThat(json.get("sourceChatRoomId").asLong()).isEqualTo(roomId);
        assertThat(json.get("sourceChatMessageId").asLong()).isEqualTo(sent.getId());
    }
}
