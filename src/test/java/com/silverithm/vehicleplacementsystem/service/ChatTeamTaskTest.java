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
import com.silverithm.vehicleplacementsystem.dto.ChatTaskDto;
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
        EncryptedPiiConverter.class, ChatMessageWriter.class, ChatTaskService.class, WorkTaskPeople.class, TeamDirectory.class, WorkTaskService.class,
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
        Relay relay() {
            return new Relay();
        }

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

    /** 업무진행도 → 채팅 변경 이벤트를 커밋 뒤에 직접 조립한 ChatService로 넘긴다(실서비스에서는 ChatService가 직접 듣는다) */
    static class Relay {
        static volatile ChatService target;

        @org.springframework.transaction.event.TransactionalEventListener(
                phase = org.springframework.transaction.event.TransactionPhase.AFTER_COMMIT)
        public void on(ChatTaskChangedEvent event) {
            if (target != null) {
                target.onChatTaskChanged(event);
            }
        }
    }

    @MockBean WorkTaskAccess workAccess;
    @MockBean WorkTaskNotifier workNotifier;
    @MockBean NotificationService notificationService;
    @MockBean ResourceScopeGuard resourceScopeGuard;

    @Autowired ChatRoomRepository chatRoomRepository;
    @Autowired ChatParticipantRepository chatParticipantRepository;
    @Autowired ChatMessageRepository chatMessageRepository;
    @Autowired ChatMessageReadRepository chatMessageReadRepository;
    @Autowired ChatMessageReactionRepository chatMessageReactionRepository;
    @Autowired ChatMessageTaskRepository taskRepository;
    @Autowired CompanyTeamRepository teamRepository;
    @Autowired CompanyTeamMemberRepository teamMemberRepository;
    @Autowired CompanyTeamSeedRepository teamSeedRepository;
    @Autowired WorkTaskRepository workTaskRepository;
    @Autowired CompanyRepository companyRepository;
    @Autowired MemberRepository memberRepository;
    @Autowired UserRepository userRepository;
    @Autowired ElderRepository elderRepository;
    @Autowired ChatMessageWriter writer;
    @Autowired ChatTaskService taskService;
    @Autowired TeamDirectory teamDirectory;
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
        Relay.target = chatService;

        new TransactionTemplate(txManager).executeWithoutResult(s -> {
            chatMessageReadRepository.deleteAll();
            teamMemberRepository.deleteAll();
            teamRepository.deleteAll();
            teamSeedRepository.deleteAll();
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

    /** 업무로 등록해서 보낸다 */
    private ChatMessageDTO sendTask(String sender, String content) {
        return chatService.sendMessage(roomId, ChatMessageCreateRequest.builder().senderId(id.get(sender))
                .senderName(sender).type("TEXT").content(content).asTask(true)
                .clientMessageId("c-" + System.nanoTime()).build());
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
        ChatMessageDTO dto = sendTask("김사무", "@요양팀 오늘 목욕 순서 확인 부탁해요 @김복순");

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
        sendTask("김사무", longText);
        assertThat(onlyWorkTask().getContent()).hasSize("[야간팀] ".length() + 200);
    }

    @Test
    @DisplayName("asTask 없이 보내면 팀을 불러도 업무가 없다 — 사진은 asTask여도 업무가 없다")
    void noTaskUnlessChosen() {
        assertThat(send("김사무", "@요양팀 약 확인").getTask()).isNull();
        assertThat(send("김사무", "그냥 인사").getTask()).isNull();
        ChatMessageDTO off = chatService.sendMessage(roomId, ChatMessageCreateRequest.builder()
                .senderId(id.get("김사무")).senderName("김사무").type("TEXT").content("@요양팀 확인").asTask(false)
                .clientMessageId("off").build());
        assertThat(off.getTask()).isNull();
        ChatMessageDTO image = chatService.sendMessage(roomId, ChatMessageCreateRequest.builder()
                .senderId(id.get("김사무")).senderName("김사무").type("IMAGE").content("@요양팀").fileUrl("x.png")
                .asTask(true).clientMessageId("img").build());
        assertThat(image.getTask()).isNull();
        assertThat(workTaskRepository.count()).isZero();
        assertThat(taskRepository.count()).isZero();
    }

    @Test
    @DisplayName("asTask로 보냈는데 부른 팀이 없어도(방에 없는 팀·팀 이름 없음) 업무는 생긴다 — 팀은 빈 목록")
    void taskWithoutTeams() {
        ChatMessageDTO none = sendTask("김사무", "이거 같이 정리해요");
        assertThat(none.getTask()).isNotNull();
        assertThat(none.getTask().status()).isEqualTo("OPEN");
        assertThat(none.getTask().teams()).isEmpty();
        assertThat(taskRepository.findByMessageId(none.getId()).orElseThrow().getTeams()).isEmpty();
        assertThat(onlyWorkTask().getContent()).isEqualTo("이거 같이 정리해요");
        assertThat(pushes()).isNotEmpty().allSatisfy(p -> assertThat(p.getTitle()).doesNotContain("호출"));

        ChatMessageDTO absent = sendTask("김사무", "@간호팀 약 확인"); // 간호사는 이 방에 없다
        assertThat(absent.getTask().teams()).isEmpty();
        assertThat(sendTask("김사무", "@사무팀장님 확인").getTask().teams()).isEmpty();
    }

    @Test
    @DisplayName("asTask 없이 팀을 불러도 팀원은 '호출했어요' 푸시를 받는다 — 업무 없이")
    void plainCallPushesWithoutTask() {
        ChatMessageDTO dto = send("김사무", "@요양팀 오늘 수고 많으셨어요");
        assertThat(dto.getTask()).isNull();
        assertThat(taskRepository.count()).isZero();
        for (String m : List.of("박요양", "최팀장")) {
            assertThat(pushTo(m).getTitle()).endsWith("— 요양팀을 호출했어요");
        }
        assertThat(pushTo("정조리").getTitle()).doesNotContain("호출");
    }

    @Test
    @DisplayName("asTask로 보내면 팀원 푸시 제목이 '요양팀에 업무를 올렸어요' — 사람마다 한 번")
    void taskCallPushTitle() {
        sendTask("김사무", "@요양팀 목욕 순서 확인");
        assertThat(pushes()).hasSize(5);
        for (String m : List.of("박요양", "최팀장")) {
            assertThat(pushTo(m).getTitle()).isEqualTo("김사무(사무원) — 요양팀에 업무를 올렸어요");
        }
        assertThat(pushTo("정조리").getTitle()).doesNotContain("업무를");
    }

    @Test
    @DisplayName("업무진행도의 생성 알림(WORK_TASK)은 나가지 않는다 — 채팅 알림만")
    void noWorkTaskCreatePush() {
        sendTask("김사무", "@요양팀 확인");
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
        ChatMessageDTO sent = sendTask("김사무", "@요양팀 목욕 확인");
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
        ChatMessageDTO sent = sendTask("김사무", "@요양팀 목욕 확인");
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

        // 다시 전달하면 담당자가 바뀐다(업무진행도도 한 명만 남는다) — 맡은 업무는 담당자(최팀장)가 넘긴다
        chatService.changeTask(sent.getId(), "assign", id.get("최팀장"), id.get("정조리"));
        assertThat(onlyWorkTask().getAssignees()).extracting("personId").containsExactly(id.get("정조리"));

        // 방에 없는 사람에게는 전달할 수 없다
        assertThatThrownBy(() -> chatService.changeTask(sent.getId(), "assign", id.get("정조리"), id.get("이간호")))
                .isInstanceOf(CustomException.class);
        // 나에게 전달하면 알림은 없다
        org.mockito.Mockito.clearInvocations(notificationService);
        chatService.changeTask(sent.getId(), "assign", id.get("정조리"), id.get("정조리"));
        assertThat(pushes()).isEmpty();
    }

    @Test
    @DisplayName("완료 → DONE, 수행도 100·완료 시각, 처음 보낸 사람에게 알림. 보낸 사람이 직접 끝내면 알림 없음")
    void completeAndReopen() {
        ChatMessageDTO sent = sendTask("김사무", "@요양팀 목욕 확인");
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

        // 보낸 사람이 직접 끝내면 본인에게는 알림이 없고, 담당자에게만 간다
        org.mockito.Mockito.clearInvocations(notificationService);
        chatService.changeTask(sent.getId(), "complete", id.get("김사무"), null);
        assertThat(pushes()).hasSize(1);
        assertThat(pushTo("박요양").getTitle()).isEqualTo("김사무 — 업무를 완료했어요");
        assertThat(pushTo("김사무")).isNull();
    }

    @Test
    @DisplayName("아무도 안 맡은 업무를 팀원이 끝내면 그 사람이 담당자도 된다 — 되돌리면 ASSIGNED")
    void completerBecomesAssignee() {
        ChatMessageDTO sent = sendTask("김사무", "@요양팀 목욕 확인");
        ChatMessageDTO done = chatService.changeTask(sent.getId(), "complete", id.get("최팀장"), null);
        assertThat(done.getTask().assigneeId()).isEqualTo(id.get("최팀장"));
        assertThat(done.getTask().completedById()).isEqualTo(id.get("최팀장"));
        assertThat(onlyWorkTask().getAssignees()).extracting("personId").containsExactly(id.get("최팀장"));
        assertThat(chatService.changeTask(sent.getId(), "reopen", id.get("최팀장"), null).getTask().status())
                .isEqualTo("ASSIGNED");
    }

    @Test
    @DisplayName("방 참가자가 아니면 403, 업무가 없는 글은 404, 알 수 없는 동작은 400")
    void guards() {
        ChatMessageDTO sent = sendTask("김사무", "@요양팀 목욕 확인");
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
        ChatMessageDTO sent = sendTask("김사무", "@요양팀 목욕 확인");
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
        sendTask("김사무", "@요양팀 목욕 확인");
        sendTask("김사무", "@사무팀 서류");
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
                .senderName("김사무").type("TEXT").content("@요양팀 다른 방").asTask(true).clientMessageId("o1").build());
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


    // ═════════════ 허점 고치기 (B1~B6) ═════════════

    private String statusOf(Long messageId) {
        return taskRepository.findByMessageId(messageId).orElseThrow().getStatus();
    }

    private ChatMessageDTO task(String content) {
        return sendTask("김사무", content);
    }

    private void joinAdmin() {
        new TransactionTemplate(txManager).executeWithoutResult(st -> {
            Company company = companyRepository.findById(companyId).orElseThrow();
            Member m = Member.builder().name("원장").username("원장").password("pw").email("won@t.test")
                    .role(Member.Role.ADMIN).status(Member.MemberStatus.ACTIVE).company(company).build();
            ReflectionTestUtils.setField(m, "createdAt", LocalDateTime.now());
            m = memberRepository.save(m);
            id.put("원장", String.valueOf(m.getId()));
            chatParticipantRepository.save(ChatParticipant.builder()
                    .chatRoom(chatRoomRepository.findById(roomId).orElseThrow()).userId(String.valueOf(m.getId()))
                    .memberId(m.getId()).userName("원장").isActive(true).build());
        });
    }

    private void call(Long messageId, String action, String caller, String target) {
        chatService.changeTask(messageId, action, id.get(caller), target == null ? null : id.get(target));
    }

    private void assertDenied(int status, String message, Runnable call) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(CustomException.class, e -> {
            assertThat(e.getHttpStatus().value()).isEqualTo(status);
            assertThat(e.getMessage()).contains(message);
        });
    }

    @Test
    @DisplayName("B1 권한표 — 내가 할게요·OPEN 전달은 방 누구나, 맡은 업무 전달·완료는 담당자·요청한 사람·관리자")
    void permissionTakeAssignComplete() {
        joinAdmin();
        // take: 팀원이 아니어도 방 사람이면 누구나
        ChatMessageDTO a = task("@요양팀 a");
        call(a.getId(), "take", "정조리", null);
        assertThat(taskRepository.findByMessageId(a.getId()).orElseThrow().getAssigneeId()).isEqualTo(id.get("정조리"));
        assertDenied(409, "정조리님이 이미 맡았어요", () -> call(a.getId(), "take", "박요양", null));

        // 맡은 업무의 전달: 남은 403, 담당자·요청한 사람·관리자 OK
        String deny = "담당자·요청한 사람·관리자만 전달할 수 있어요";
        assertDenied(403, deny, () -> call(a.getId(), "assign", "박요양", "최팀장"));
        call(a.getId(), "assign", "정조리", "박요양");   // 담당자
        call(a.getId(), "assign", "김사무", "최팀장");   // 요청한 사람
        call(a.getId(), "assign", "원장", "정조리");     // 관리자
        assertThat(taskRepository.findByMessageId(a.getId()).orElseThrow().getAssigneeId()).isEqualTo(id.get("정조리"));

        // 아직 아무도 안 맡았으면 전달은 누구나
        ChatMessageDTO open = task("@요양팀 open");
        call(open.getId(), "assign", "정조리", "최팀장");

        // 맡은 업무의 완료
        String denyDone = "담당자·요청한 사람·관리자만 완료할 수 있어요";
        assertDenied(403, denyDone, () -> call(a.getId(), "complete", "박요양", null)); // 팀원이어도 맡은 업무는 안 된다
        call(a.getId(), "complete", "정조리", null);
        ChatMessageDTO b = task("@요양팀 b");
        call(b.getId(), "take", "정조리", null);
        call(b.getId(), "complete", "김사무", null);
        ChatMessageDTO c = task("@요양팀 c");
        call(c.getId(), "take", "정조리", null);
        call(c.getId(), "complete", "원장", null);
        assertThat(taskRepository.findByMessageId(c.getId()).orElseThrow().getCompletedById()).isEqualTo(id.get("원장"));

        // 아무도 안 맡은 업무의 완료: 요청한 사람·관리자·팀원 OK, 그 밖은 403
        ChatMessageDTO d = task("@요양팀 d");
        assertDenied(403, denyDone, () -> call(d.getId(), "complete", "정조리", null));
        assertThat(statusOf(d.getId())).isEqualTo("OPEN");
        call(d.getId(), "complete", "박요양", null); // 팀원 — 끝낸 사람이 담당자
        ChatMessageTask doneByTeam = taskRepository.findByMessageId(d.getId()).orElseThrow();
        assertThat(doneByTeam.getAssigneeId()).isEqualTo(id.get("박요양"));
        assertThat(doneByTeam.getStatus()).isEqualTo("DONE");
        ChatMessageDTO e1 = task("@요양팀 e1");
        call(e1.getId(), "complete", "김사무", null); // 요청한 사람
        ChatMessageDTO e2 = task("@요양팀 e2");
        call(e2.getId(), "complete", "원장", null);   // 관리자
        assertThat(statusOf(e2.getId())).isEqualTo("DONE");
    }

    @Test
    @DisplayName("B1 권한표 — 완료 되돌리기는 끝낸 사람·담당자·요청한 사람·관리자, 업무 아님은 요청한 사람·관리자")
    void permissionReopenAndDismiss() {
        joinAdmin();
        String denyReopen = "완료한 사람·담당자·요청한 사람·관리자만 되돌릴 수 있어요";
        for (String who : new String[]{"김사무", "원장", "최팀장"}) {
            ChatMessageDTO m = task("@요양팀 reopen-" + who);
            call(m.getId(), "take", "박요양", null);   // 담당자 박요양
            call(m.getId(), "assign", "박요양", "최팀장");
            call(m.getId(), "complete", "최팀장", null);  // 끝낸 사람 최팀장(담당자도)
            assertDenied(403, denyReopen, () -> call(m.getId(), "reopen", "정조리", null));
            assertDenied(403, denyReopen, () -> call(m.getId(), "reopen", "박요양", null)); // 넘겨 준 옛 담당자는 이제 남
            call(m.getId(), "reopen", who, null); // 요청한 사람·관리자·끝낸 사람(=지금 담당자)
            assertThat(statusOf(m.getId())).isEqualTo("ASSIGNED");
        }
        // 끝낸 사람 ≠ 담당자인 경우: 요청한 사람이 대신 끝냈다면 그 사람도, 담당자도 되돌릴 수 있다
        ChatMessageDTO m = task("@요양팀 reopen-completer");
        call(m.getId(), "take", "박요양", null);
        call(m.getId(), "complete", "원장", null);
        call(m.getId(), "reopen", "원장", null);
        call(m.getId(), "complete", "원장", null);
        call(m.getId(), "reopen", "박요양", null); // 담당자
        assertThat(statusOf(m.getId())).isEqualTo("ASSIGNED");

        // 업무 아님: 요청한 사람·관리자만
        String denyDismiss = "요청한 사람·관리자만 업무에서 뺄 수 있어요";
        ChatMessageDTO d1 = task("@요양팀 수고 많으셨어요");
        assertDenied(403, denyDismiss, () -> call(d1.getId(), "dismiss", "박요양", null)); // 팀원이어도 안 된다
        assertDenied(403, denyDismiss, () -> call(d1.getId(), "dismiss", "정조리", null));
        call(d1.getId(), "dismiss", "김사무", null);
        ChatMessageDTO d2 = task("@요양팀 수고 2");
        call(d2.getId(), "dismiss", "원장", null);
        assertThat(statusOf(d2.getId())).isEqualTo("DISMISSED");
        // 누가 맡았거나 끝난 업무는 뺄 수 없다
        ChatMessageDTO d3 = task("@요양팀 맡은 것");
        call(d3.getId(), "take", "박요양", null);
        assertDenied(409, "누가 맡은 업무는 뺄 수 없어요", () -> call(d3.getId(), "dismiss", "김사무", null));
        call(d3.getId(), "complete", "박요양", null);
        assertDenied(409, "누가 맡은 업무는 뺄 수 없어요", () -> call(d3.getId(), "dismiss", "김사무", null));
        // 되돌리기는 끝난 업무에서만 — 안 끝났으면 그대로(권한 없는 사람이 눌러도 아무 일 없다)
        ChatMessageDTO d4 = task("@요양팀 아직");
        call(d4.getId(), "reopen", "정조리", null);
        assertThat(statusOf(d4.getId())).isEqualTo("OPEN");
    }

    @Test
    @DisplayName("업무 아님 — DISMISSED, 짝 업무는 지워지고 글은 남고, TASK_UPDATED가 나가고, 더는 맡기·전달·완료가 안 된다. 되풀이해도 그대로")
    void dismiss() {
        ChatMessageDTO sent = task("@요양팀 오늘 수고 많으셨어요");
        assertThat(workTaskRepository.count()).isEqualTo(1);
        org.mockito.Mockito.clearInvocations(messagingTemplate);

        ChatMessageDTO dto = chatService.changeTask(sent.getId(), "dismiss", id.get("김사무"), null);
        assertThat(dto.getTask().status()).isEqualTo("DISMISSED");
        assertThat(workTaskRepository.count()).isZero();
        ChatMessageTask row = taskRepository.findByMessageId(sent.getId()).orElseThrow();
        assertThat(row.getWorkTaskId()).isNull();
        assertThat(chatMessageRepository.findById(sent.getId()).orElseThrow().getIsDeleted()).isFalse();

        ChatWebSocketMessage ws = lastTaskUpdated();
        assertThat(ws.getMessage().getId()).isEqualTo(sent.getId());
        assertThat(ws.getMessage().getTask().status()).isEqualTo("DISMISSED");

        for (String action : new String[]{"take", "complete"}) {
            assertDenied(409, "업무에서 뺀 글이에요", () -> call(sent.getId(), action, "박요양", null));
        }
        assertDenied(409, "업무에서 뺀 글이에요", () -> call(sent.getId(), "assign", "박요양", "최팀장"));
        // 한 번 더 눌러도 그대로(조용히)
        assertThat(chatService.changeTask(sent.getId(), "dismiss", id.get("김사무"), null).getTask().status())
                .isEqualTo("DISMISSED");
        // 글 목록에서도 DISMISSED로 실린다(클라이언트가 단추를 그리지 않는다)
        assertThat(chatService.getMessages(roomId, 0, 20, id.get("김사무")).get(0).getTask().status())
                .isEqualTo("DISMISSED");
    }

    private ChatWebSocketMessage lastTaskUpdated() {
        ArgumentCaptor<Object> payload = ArgumentCaptor.forClass(Object.class);
        verify(messagingTemplate, atLeastOnce()).convertAndSend(eq("/topic/chat/" + roomId), payload.capture());
        ChatWebSocketMessage last = null;
        for (Object o : payload.getAllValues()) {
            if (o instanceof ChatWebSocketMessage w && "TASK_UPDATED".equals(w.getType())) {
                last = w;
            }
        }
        assertThat(last).as("TASK_UPDATED가 방송됨").isNotNull();
        return last;
    }

    @Test
    @DisplayName("B2 동시에 누르면 늦은 쪽이 409 — '방금 다른 사람이 먼저 바꿨어요', 그리고 버전이 오른다")
    void optimisticLock() {
        ChatMessageDTO sent = task("@요양팀 목욕 확인");
        Long before = taskRepository.findByMessageId(sent.getId()).orElseThrow().getVersion();

        assertThatThrownBy(() -> new TransactionTemplate(txManager).execute(st -> {
            // 이 트랜잭션이 옛 버전의 업무를 읽어 둔 사이에
            taskRepository.findByMessageId(sent.getId()).orElseThrow();
            TransactionTemplate other = new TransactionTemplate(txManager);
            other.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            other.executeWithoutResult(st2 -> {
                ChatMessageTask t = taskRepository.findByMessageId(sent.getId()).orElseThrow();
                t.assignTo(id.get("최팀장"), "최팀장", "최팀장", LocalDateTime.now());
                taskRepository.saveAndFlush(t);
            });
            // 다른 사람이 먼저 맡은 줄 모르고 같은 업무를 누른다
            chatService.changeTask(sent.getId(), "take", id.get("박요양"), null);
            return null;
        })).isInstanceOfSatisfying(CustomException.class, e -> {
            assertThat(e.getHttpStatus().value()).isEqualTo(409);
            assertThat(e.getMessage()).isEqualTo("방금 다른 사람이 먼저 바꿨어요. 다시 확인해 주세요");
        });

        ChatMessageTask after = taskRepository.findByMessageId(sent.getId()).orElseThrow();
        assertThat(after.getVersion()).isGreaterThan(before);
        assertThat(after.getAssigneeId()).isEqualTo(id.get("최팀장")); // 먼저 누른 쪽이 이겼다
    }

    // ───────────── B3 글을 고쳤을 때 ─────────────

    private void edit(ChatMessageDTO sent, String sender, String content) {
        // 실서비스에서는 ChatService.editMessage가 @Transactional이다 — 직접 조립한 객체라 트랜잭션을 씌운다
        new TransactionTemplate(txManager).executeWithoutResult(
                st -> chatService.editMessage(roomId, sent.getId(), content, id.get(sender)));
    }

    @Test
    @DisplayName("E 업무가 없는 글을 고쳐 팀을 불러도 업무가 생기지 않고 푸시도 없다")
    void editNeverCreatesTask() {
        ChatMessageDTO sent = send("김사무", "그냥 인사");
        org.mockito.Mockito.clearInvocations(notificationService, messagingTemplate);

        edit(sent, "김사무", "@요양팀 목욕 확인 부탁해요");

        assertThat(taskRepository.findByMessageId(sent.getId())).isEmpty();
        assertThat(workTaskRepository.count()).isZero();
        assertThat(pushes()).isEmpty();
    }

    @Test
    @DisplayName("E OPEN 업무는 고친 글에 맞춰 팀·짝 업무 내용이 바뀌고, 팀이 없어져도 업무는 남는다")
    void editOpenTask() {
        ChatMessageDTO sent = task("@요양팀 첫 글");
        edit(sent, "김사무", "@사무팀 서류 정리");
        ChatMessageTask task = taskRepository.findByMessageId(sent.getId()).orElseThrow();
        assertThat(task.teamList()).containsExactly("사무팀");
        assertThat(onlyWorkTask().getContent()).isEqualTo("[사무팀] @사무팀 서류 정리");

        edit(sent, "김사무", "@요양팀 @사무팀 " + "가".repeat(300));
        assertThat(taskRepository.findByMessageId(sent.getId()).orElseThrow().teamList())
                .containsExactly("요양팀", "사무팀");
        assertThat(onlyWorkTask().getContent()).hasSize("[요양팀·사무팀] ".length() + 200);

        org.mockito.Mockito.clearInvocations(notificationService);
        edit(sent, "김사무", "생각해 보니 그냥 인사");
        ChatMessageTask kept = taskRepository.findByMessageId(sent.getId()).orElseThrow();
        assertThat(kept.getStatus()).isEqualTo("OPEN");
        assertThat(kept.teamList()).isEmpty();
        assertThat(onlyWorkTask().getContent()).isEqualTo("생각해 보니 그냥 인사");
        assertThat(pushes()).isEmpty();
    }

    @Test
    @DisplayName("B3 ASSIGNED·DONE 업무는 짝 업무 내용만 따라가고 팀·상태는 그대로 — 팀 멘션을 지워도 업무는 안 사라진다")
    void editAssignedAndDone() {
        ChatMessageDTO sent = task("@요양팀 첫 글");
        call(sent.getId(), "take", "박요양", null);
        edit(sent, "김사무", "@요양팀 고친 글");
        assertThat(statusOf(sent.getId())).isEqualTo("ASSIGNED");
        assertThat(onlyWorkTask().getContent()).isEqualTo("[요양팀] @요양팀 고친 글");

        edit(sent, "김사무", "팀 멘션을 지운 글");
        assertThat(taskRepository.findByMessageId(sent.getId()).orElseThrow().teamList()).containsExactly("요양팀");
        assertThat(statusOf(sent.getId())).isEqualTo("ASSIGNED");
        assertThat(onlyWorkTask().getContent()).isEqualTo("[요양팀] 팀 멘션을 지운 글");

        call(sent.getId(), "complete", "박요양", null);
        edit(sent, "김사무", "@사무팀 끝난 뒤에 고침");
        assertThat(statusOf(sent.getId())).isEqualTo("DONE");
        assertThat(taskRepository.findByMessageId(sent.getId()).orElseThrow().teamList()).containsExactly("요양팀");
        assertThat(onlyWorkTask().getContent()).isEqualTo("[요양팀] @사무팀 끝난 뒤에 고침");
        assertThat(onlyWorkTask().getProgress()).isEqualTo(100);
    }

    @Test
    @DisplayName("B3 업무 아님으로 뺀 글은 고쳐도 다시 업무가 되지 않는다")
    void editKeepsDismissed() {
        ChatMessageDTO sent = task("@요양팀 수고 많으셨어요");
        call(sent.getId(), "dismiss", "김사무", null);
        org.mockito.Mockito.clearInvocations(notificationService);

        edit(sent, "김사무", "@요양팀 목욕 확인 부탁해요");
        assertThat(statusOf(sent.getId())).isEqualTo("DISMISSED");
        assertThat(workTaskRepository.count()).isZero();
        assertThat(pushes()).isEmpty();
    }

    // ───────────── E 업무로 만들기 ─────────────

    @Test
    @DisplayName("E 업무로 만들기 — 보낸 사람이 누르면 업무·짝 업무가 생기고 TASK_UPDATED 방송, 그 팀원에게만 알림(누른 사람 제외)")
    void makeTask() {
        ChatMessageDTO sent = send("김사무", "@요양팀 목욕 순서 확인 부탁해요");
        assertThat(sent.getTask()).isNull();
        org.mockito.Mockito.clearInvocations(notificationService, messagingTemplate);

        ChatMessageDTO dto = chatService.changeTask(sent.getId(), "make", id.get("김사무"), null);

        assertThat(dto.getId()).isEqualTo(sent.getId());
        assertThat(dto.getTask().status()).isEqualTo("OPEN");
        assertThat(dto.getTask().teams()).containsExactly("요양팀");
        assertThat(onlyWorkTask().getContent()).isEqualTo("[요양팀] @요양팀 목욕 순서 확인 부탁해요");
        assertThat(onlyWorkTask().getSourceChatMessageId()).isEqualTo(sent.getId());
        ChatWebSocketMessage ws = lastTaskUpdated();
        assertThat(ws.getMessage().getId()).isEqualTo(sent.getId());
        assertThat(ws.getMessage().getTask().teams()).containsExactly("요양팀");

        assertThat(pushes()).extracting(FCMNotificationRequestDTO::getRecipientUserId)
                .containsExactlyInAnyOrder(id.get("박요양"), id.get("최팀장"));
        FCMNotificationRequestDTO p = pushTo("박요양");
        assertThat(p.getTitle()).isEqualTo("김사무 — 업무로 올렸어요");
        assertThat(p.getType()).isEqualTo("CHAT");
        assertThat(p.getRelatedEntityId()).isEqualTo(roomId);
        assertThat(p.getData()).containsEntry("messageId", String.valueOf(sent.getId()));
        assertThat(pushTo("김사무")).isNull();
    }

    @Test
    @DisplayName("E 업무로 만들기 — 팀 없는 글도 된다(팀 빈 목록, 알림 없음). 관리자도 누를 수 있다")
    void makeTaskWithoutTeamsAndAdmin() {
        joinAdmin();
        ChatMessageDTO sent = send("김사무", "이거 같이 정리해요");
        org.mockito.Mockito.clearInvocations(notificationService);

        ChatMessageDTO dto = chatService.changeTask(sent.getId(), "make", id.get("원장"), null);
        assertThat(dto.getTask().teams()).isEmpty();
        assertThat(dto.getTask().status()).isEqualTo("OPEN");
        assertThat(onlyWorkTask().getContent()).isEqualTo("이거 같이 정리해요");
        assertThat(pushes()).isEmpty();
    }

    @Test
    @DisplayName("E 업무로 만들기 권한·검사 — 남은 403, 사진·지운 글 400, 이미 업무면 409(맡은·끝난 것도)")
    void makeTaskGuards() {
        joinAdmin();
        ChatMessageDTO sent = send("김사무", "@요양팀 확인");
        assertDenied(403, "보낸 사람·관리자만 업무로 만들 수 있어요", () -> call(sent.getId(), "make", "박요양", null));
        assertDenied(403, "보낸 사람·관리자만 업무로 만들 수 있어요", () -> call(sent.getId(), "make", "최팀장", null));
        assertThat(taskRepository.count()).isZero();

        ChatMessageDTO image = chatService.sendMessage(roomId, ChatMessageCreateRequest.builder()
                .senderId(id.get("김사무")).senderName("김사무").type("IMAGE").content("x").fileUrl("x.png")
                .clientMessageId("img-make").build());
        assertDenied(400, "글로 된 메시지만 업무로 만들 수 있어요", () -> call(image.getId(), "make", "김사무", null));
        ChatMessageDTO gone = send("김사무", "곧 지울 글");
        deleteMessage(gone);
        assertDenied(400, "글로 된 메시지만 업무로 만들 수 있어요", () -> call(gone.getId(), "make", "김사무", null));

        call(sent.getId(), "make", "김사무", null);
        assertDenied(409, "이미 업무예요", () -> call(sent.getId(), "make", "김사무", null));
        call(sent.getId(), "take", "박요양", null);
        assertDenied(409, "이미 업무예요", () -> call(sent.getId(), "make", "원장", null));
        call(sent.getId(), "complete", "박요양", null);
        assertDenied(409, "이미 업무예요", () -> call(sent.getId(), "make", "김사무", null));
        assertThat(workTaskRepository.count()).isEqualTo(1);
    }

    @Test
    @DisplayName("E '업무 아님'으로 뺀 글은 업무로 만들기로 되살아난다 — OPEN, 담당자 비움, 새 짝 업무, 알림")
    void makeTaskRevivesDismissed() {
        ChatMessageDTO sent = sendTask("김사무", "@요양팀 수고 많으셨어요");
        Long firstTaskId = taskRepository.findByMessageId(sent.getId()).orElseThrow().getId();
        call(sent.getId(), "dismiss", "김사무", null);
        assertThat(workTaskRepository.count()).isZero();
        org.mockito.Mockito.clearInvocations(notificationService, messagingTemplate);

        ChatMessageDTO dto = chatService.changeTask(sent.getId(), "make", id.get("김사무"), null);

        assertThat(dto.getTask().status()).isEqualTo("OPEN");
        assertThat(dto.getTask().assigneeId()).isNull();
        ChatMessageTask row = taskRepository.findByMessageId(sent.getId()).orElseThrow();
        assertThat(row.getId()).isEqualTo(firstTaskId); // 같은 행을 되살렸다
        assertThat(row.getWorkTaskId()).isNotNull();
        assertThat(onlyWorkTask().getId()).isEqualTo(row.getWorkTaskId());
        assertThat(lastTaskUpdated().getMessage().getTask().status()).isEqualTo("OPEN");
        assertThat(pushes()).extracting(FCMNotificationRequestDTO::getRecipientUserId)
                .containsExactlyInAnyOrder(id.get("박요양"), id.get("최팀장"));
        // 되살린 뒤에는 다시 맡기·완료가 된다
        call(sent.getId(), "take", "박요양", null);
        assertThat(statusOf(sent.getId())).isEqualTo("ASSIGNED");
    }

    // ───────────── B4 업무진행도 ↔ 채팅 ─────────────

    private void asWorkCaller(String name, boolean admin) {
        org.mockito.Mockito.when(workAccess.requireCaller()).thenReturn(new WorkTaskAccess.Caller(
                id.get(name), name, companyRepository.findById(companyId).orElseThrow(), admin));
    }

    @Autowired WorkTaskService workTaskService;

    private com.silverithm.vehicleplacementsystem.dto.WorkTaskDto.Input input(Integer progress, String... assignees) {
        return new com.silverithm.vehicleplacementsystem.dto.WorkTaskDto.Input("[요양팀] 목욕", "NORMAL", progress, null,
                List.of(assignees));
    }

    @Test
    @DisplayName("B4 수행도 100 → 채팅 업무 완료(부른 사람이 끝낸 사람), 100에서 내리면 되돌림, 방송까지")
    void progressSyncsToChat() {
        ChatMessageDTO sent = task("@요양팀 목욕 확인");
        call(sent.getId(), "take", "박요양", null);
        Long workId = onlyWorkTask().getId();
        org.mockito.Mockito.clearInvocations(messagingTemplate);

        asWorkCaller("최팀장", true);
        workTaskService.updateProgress(workId, 100);
        ChatMessageTask done = taskRepository.findByMessageId(sent.getId()).orElseThrow();
        assertThat(done.getStatus()).isEqualTo("DONE");
        assertThat(done.getCompletedById()).isEqualTo(id.get("최팀장"));
        assertThat(done.getCompletedByName()).isEqualTo("최팀장");
        assertThat(done.getCompletedAt()).isNotNull();
        ChatWebSocketMessage ws = lastTaskUpdated();
        assertThat(ws.getMessage().getId()).isEqualTo(sent.getId());
        assertThat(ws.getMessage().getTask().status()).isEqualTo("DONE");

        org.mockito.Mockito.clearInvocations(messagingTemplate);
        workTaskService.updateProgress(workId, 40);
        ChatMessageTask back = taskRepository.findByMessageId(sent.getId()).orElseThrow();
        assertThat(back.getStatus()).isEqualTo("ASSIGNED"); // 담당자(박요양)가 있다
        assertThat(back.getCompletedById()).isNull();
        assertThat(lastTaskUpdated().getMessage().getTask().status()).isEqualTo("ASSIGNED");

        // 이미 DONE인 채팅 업무에 또 100을 줘도 상태는 그대로 — 수행도·기한·담당자가 띠에 보이므로 방송은 늘 나간다
        workTaskService.updateProgress(workId, 100);
        org.mockito.Mockito.clearInvocations(messagingTemplate);
        workTaskService.updateProgress(workId, 100);
        assertThat(lastTaskUpdated().getMessage().getTask().status()).isEqualTo("DONE");
        // 아직 안 끝난 상태에서 40→60처럼 100과 상관없는 변경은 완료·되돌리기를 일으키지 않는다
        workTaskService.update(workId, input(60, id.get("박요양")));
        assertThat(statusOf(sent.getId())).isEqualTo("ASSIGNED");
    }

    @Test
    @DisplayName("B4 업무진행도에서 담당자를 바꾸면 채팅 담당자도 — 첫 담당자, 끝난 업무는 DONE 유지, 담당자가 없어지면 OPEN")
    void assigneeSyncsToChat() {
        ChatMessageDTO sent = task("@요양팀 목욕 확인");
        Long workId = onlyWorkTask().getId();
        org.mockito.Mockito.clearInvocations(messagingTemplate);

        asWorkCaller("김사무", true);
        workTaskService.update(workId, input(0, id.get("최팀장"), id.get("박요양")));
        ChatMessageTask t = taskRepository.findByMessageId(sent.getId()).orElseThrow();
        assertThat(t.getStatus()).isEqualTo("ASSIGNED");
        assertThat(t.getAssigneeId()).isEqualTo(id.get("최팀장")); // 첫 담당자
        assertThat(t.getAssigneeName()).isEqualTo("최팀장");
        assertThat(t.getAssignedByName()).isEqualTo("김사무");
        assertThat(lastTaskUpdated().getMessage().getTask().assigneeId()).isEqualTo(id.get("최팀장"));

        // 끝난 업무의 담당자가 바뀌어도 DONE
        workTaskService.update(workId, input(100, id.get("정조리")));
        ChatMessageTask done = taskRepository.findByMessageId(sent.getId()).orElseThrow();
        assertThat(done.getStatus()).isEqualTo("DONE");
        assertThat(done.getAssigneeId()).isEqualTo(id.get("정조리"));
        workTaskService.update(workId, input(100, id.get("박요양")));
        assertThat(taskRepository.findByMessageId(sent.getId()).orElseThrow().getStatus()).isEqualTo("DONE");

        // 담당자가 한 명도 없게 되면(직접 비운다) 담당자 null · 아직 안 끝났으면 OPEN
        workTaskService.update(workId, input(30, id.get("박요양")));
        new TransactionTemplate(txManager).executeWithoutResult(st -> {
            WorkTask w = workTaskRepository.findById(workId).orElseThrow();
            w.reconcileAssignees(Map.of());
            workTaskRepository.save(w);
            taskService.syncFromWorkTask(w, false, id.get("김사무"), "김사무");
        });
        ChatMessageTask cleared = taskRepository.findByMessageId(sent.getId()).orElseThrow();
        assertThat(cleared.getAssigneeId()).isNull();
        assertThat(cleared.getStatus()).isEqualTo("OPEN");
    }

    @Test
    @DisplayName("B4 업무진행도에서 짝 업무를 지우면 채팅 업무는 DISMISSED, workTaskId는 null, 방송된다")
    void workTaskDeleteDismissesChat() {
        ChatMessageDTO sent = task("@요양팀 목욕 확인");
        call(sent.getId(), "take", "박요양", null);
        Long workId = onlyWorkTask().getId();
        org.mockito.Mockito.clearInvocations(messagingTemplate);

        asWorkCaller("김사무", true);
        workTaskService.delete(workId);

        assertThat(workTaskRepository.count()).isZero();
        ChatMessageTask t = taskRepository.findByMessageId(sent.getId()).orElseThrow();
        assertThat(t.getStatus()).isEqualTo("DISMISSED");
        assertThat(t.getWorkTaskId()).isNull();
        assertThat(lastTaskUpdated().getMessage().getTask().status()).isEqualTo("DISMISSED");
    }

    @Test
    @DisplayName("B4 채팅과 상관없는 업무진행도 업무는 채팅을 건드리지 않는다")
    void plainWorkTaskIgnored() {
        asWorkCaller("김사무", true);
        var created = workTaskService.create(input(0, id.get("박요양")));
        org.mockito.Mockito.clearInvocations(messagingTemplate);
        workTaskService.updateProgress(created.id(), 100);
        workTaskService.delete(created.id());
        verify(messagingTemplate, org.mockito.Mockito.never())
                .convertAndSend(eq("/topic/chat/" + roomId), org.mockito.ArgumentMatchers.<Object>any());
    }

    // ───────────── B5 글·방을 지워도 일한 기록은 남는다 ─────────────

    private void deleteMessage(ChatMessageDTO sent) {
        new TransactionTemplate(txManager).executeWithoutResult(
                st -> chatService.deleteMessage(roomId, sent.getId(), id.get("김사무")));
    }

    @Test
    @DisplayName("B5 글을 지우면 OPEN·업무 아님의 짝 업무는 지우고, 맡았거나 끝낸 업무의 짝 업무는 남기되 채팅과의 연결만 끊는다")
    void deleteMessageKeepsAssignedAndDone() {
        ChatMessageDTO open = task("@요양팀 open");
        ChatMessageDTO dismissed = task("@요양팀 dismissed");
        call(dismissed.getId(), "dismiss", "김사무", null);
        ChatMessageDTO assigned = task("@요양팀 assigned");
        call(assigned.getId(), "take", "박요양", null);
        ChatMessageDTO done = task("@요양팀 done");
        call(done.getId(), "take", "박요양", null);
        call(done.getId(), "complete", "박요양", null);
        assertThat(workTaskRepository.count()).isEqualTo(3); // dismissed 몫은 이미 지워졌다

        deleteMessage(open);
        assertThat(workTaskRepository.count()).isEqualTo(2);
        deleteMessage(dismissed);
        assertThat(workTaskRepository.count()).isEqualTo(2);
        deleteMessage(assigned);
        deleteMessage(done);

        assertThat(taskRepository.count()).isZero();
        List<WorkTask> kept = workTaskRepository.findAll();
        assertThat(kept).hasSize(2).allSatisfy(w -> {
            assertThat(w.getSourceChatRoomId()).isNull();
            assertThat(w.getSourceChatMessageId()).isNull();
        });
        assertThat(kept).extracting(WorkTask::getContent)
                .containsExactlyInAnyOrder("[요양팀] @요양팀 assigned", "[요양팀] @요양팀 done");
    }

    @Test
    @DisplayName("B5 방을 지울 때도 같은 규칙 — 맡은 업무의 짝 업무는 남는다")
    void deleteRoomKeepsAssignedWork() {
        ChatMessageDTO open = task("@요양팀 open");
        ChatMessageDTO assigned = task("@요양팀 assigned");
        call(assigned.getId(), "take", "박요양", null);

        new TransactionTemplate(txManager).executeWithoutResult(
                st -> taskService.deleteForRoom(roomId));

        assertThat(taskRepository.count()).isZero();
        assertThat(workTaskRepository.findAll()).hasSize(1).allSatisfy(w -> {
            assertThat(w.getContent()).isEqualTo("[요양팀] @요양팀 assigned");
            assertThat(w.getSourceChatMessageId()).isNull();
        });
        assertThat(open.getId()).isNotNull();
    }

    // ───────────── B6 알림 ─────────────

    @Test
    @DisplayName("B6 내가 할게요 → 요청한 사람에게 '업무를 맡았어요', 요청한 사람이 직접 맡거나 같은 사람이 또 눌러도 알림 없음")
    void notifyOnTake() {
        ChatMessageDTO sent = task("@요양팀 목욕 확인");
        org.mockito.Mockito.clearInvocations(notificationService);

        call(sent.getId(), "take", "박요양", null);
        assertThat(pushes()).hasSize(1);
        FCMNotificationRequestDTO push = pushTo("김사무");
        assertThat(push.getTitle()).isEqualTo("박요양 — 업무를 맡았어요");
        assertThat(push.getType()).isEqualTo("CHAT");
        assertThat(push.getRelatedEntityId()).isEqualTo(roomId);
        assertThat(push.getData()).containsEntry("roomId", String.valueOf(roomId))
                .containsEntry("messageId", String.valueOf(sent.getId()));

        org.mockito.Mockito.clearInvocations(notificationService);
        call(sent.getId(), "take", "박요양", null); // 이미 내가 맡았다
        assertThat(pushes()).isEmpty();

        ChatMessageDTO mine = task("@요양팀 내가 쓴 글");
        org.mockito.Mockito.clearInvocations(notificationService);
        call(mine.getId(), "take", "김사무", null); // 요청한 사람이 직접 — 본인에게는 안 간다
        assertThat(pushes()).isEmpty();
    }

    @Test
    @DisplayName("B6 전달 → 받은 사람에게, 그리고 이전 담당자가 나도 받은 사람도 아니면 '넘겼어요'. 자기 자신에게는 안 간다")
    void notifyOnAssign() {
        ChatMessageDTO sent = task("@요양팀 목욕 확인");
        call(sent.getId(), "take", "박요양", null);
        org.mockito.Mockito.clearInvocations(notificationService);

        call(sent.getId(), "assign", "김사무", "최팀장"); // 요청한 사람이 박요양 → 최팀장
        assertThat(pushes()).hasSize(2);
        assertThat(pushTo("최팀장").getTitle()).isEqualTo("김사무 — 업무를 맡겼어요");
        assertThat(pushTo("박요양").getTitle()).isEqualTo("김사무 — 업무를 최팀장님에게 넘겼어요");

        org.mockito.Mockito.clearInvocations(notificationService);
        call(sent.getId(), "assign", "최팀장", "정조리"); // 담당자가 직접 넘김 — 이전 담당자(나)에게는 안 간다
        assertThat(pushes()).hasSize(1);
        assertThat(pushTo("정조리").getTitle()).isEqualTo("최팀장 — 업무를 맡겼어요");

        org.mockito.Mockito.clearInvocations(notificationService);
        call(sent.getId(), "assign", "김사무", "정조리"); // 같은 사람에게 다시 — 이전 담당자=받은 사람이라 한 번만
        assertThat(pushes()).hasSize(1);
        assertThat(pushTo("정조리")).isNotNull();
    }

    @Test
    @DisplayName("B6 완료 알림 — 관리자가 끝내면 요청한 사람과 담당자 둘 다, 담당자가 끝내면 요청한 사람만, 요청한 사람이 끝내면 담당자만")
    void notifyOnCompleteReal() {
        joinAdmin();
        ChatMessageDTO a = task("@요양팀 a");
        call(a.getId(), "take", "박요양", null);
        org.mockito.Mockito.clearInvocations(notificationService);
        call(a.getId(), "complete", "원장", null);
        assertThat(pushes()).hasSize(2);
        assertThat(pushTo("김사무").getTitle()).isEqualTo("원장 — 업무를 완료했어요");
        assertThat(pushTo("박요양").getTitle()).isEqualTo("원장 — 업무를 완료했어요");
        assertThat(pushTo("원장")).isNull();

        ChatMessageDTO b = task("@요양팀 b");
        call(b.getId(), "take", "박요양", null);
        org.mockito.Mockito.clearInvocations(notificationService);
        call(b.getId(), "complete", "박요양", null);
        assertThat(pushes()).hasSize(1);
        assertThat(pushTo("김사무")).isNotNull();

        ChatMessageDTO c = task("@요양팀 c");
        call(c.getId(), "take", "박요양", null);
        org.mockito.Mockito.clearInvocations(notificationService);
        call(c.getId(), "complete", "김사무", null);
        assertThat(pushes()).hasSize(1);
        assertThat(pushTo("박요양")).isNotNull();

        // 요청한 사람이 곧 담당자 — 본인이 끝내면 아무도 안 받는다(둘 다 본인)
        ChatMessageDTO d = task("@요양팀 d");
        call(d.getId(), "take", "김사무", null);
        org.mockito.Mockito.clearInvocations(notificationService);
        call(d.getId(), "complete", "김사무", null);
        assertThat(pushes()).isEmpty();

        // 요청한 사람이 곧 담당자인데 관리자가 끝내면 — 한 번만
        ChatMessageDTO e = task("@요양팀 e");
        call(e.getId(), "take", "김사무", null);
        org.mockito.Mockito.clearInvocations(notificationService);
        call(e.getId(), "complete", "원장", null);
        assertThat(pushes()).hasSize(1);
    }

    @Test
    @DisplayName("B6 완료 되돌리기 → 담당자와 끝낸 사람(내가 아니면)에게 '업무 완료를 되돌렸어요', 중복 없이")
    void notifyOnReopen() {
        joinAdmin();
        ChatMessageDTO sent = task("@요양팀 목욕 확인");
        call(sent.getId(), "take", "박요양", null);
        call(sent.getId(), "complete", "원장", null); // 담당자 박요양, 끝낸 사람 원장
        org.mockito.Mockito.clearInvocations(notificationService);

        call(sent.getId(), "reopen", "김사무", null);
        assertThat(pushes()).hasSize(2);
        assertThat(pushTo("박요양").getTitle()).isEqualTo("김사무 — 업무 완료를 되돌렸어요");
        assertThat(pushTo("원장").getTitle()).isEqualTo("김사무 — 업무 완료를 되돌렸어요");
        assertThat(pushTo("김사무")).isNull();

        // 담당자가 끝내고 담당자가 되돌리면 — 담당자=끝낸 사람=나, 받는 사람이 없다
        ChatMessageDTO mine = task("@요양팀 내 일");
        call(mine.getId(), "take", "박요양", null);
        call(mine.getId(), "complete", "박요양", null);
        org.mockito.Mockito.clearInvocations(notificationService);
        call(mine.getId(), "reopen", "박요양", null);
        assertThat(pushes()).isEmpty();

        // 담당자=끝낸 사람이고 다른 사람이 되돌리면 한 번만
        call(mine.getId(), "complete", "박요양", null);
        org.mockito.Mockito.clearInvocations(notificationService);
        call(mine.getId(), "reopen", "김사무", null);
        assertThat(pushes()).hasSize(1);
        assertThat(pushTo("박요양")).isNotNull();
    }

    // ───────────── 목록·검색에도 task ─────────────

    @Test
    @DisplayName("메시지 목록과 검색에도 task가 실린다 — 업무 없는 글은 null")
    void historyCarriesTask() {
        ChatMessageDTO withTask = sendTask("김사무", "@요양팀 목욕 확인");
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

    @Test
    @DisplayName("멘션 대상은 기관이 만든 팀을 따른다 — 정한 순서, 여러 팀에 든 사람은 각 팀에, 새로 만든 팀도 호출할 수 있다")
    void mentionTargetsFollowCustomTeams() {
        teamDirectory.ensureSeeded(companyId); // 기본 팀(사무·요양·지원·야간팀)
        new TransactionTemplate(txManager).executeWithoutResult(s -> {
            var teams = teamRepository.findByCompanyIdOrderBySortOrderAscIdAsc(companyId);
            var support = teams.stream().filter(t -> t.getName().equals("지원팀")).findFirst().orElseThrow();
            var office = teams.stream().filter(t -> t.getName().equals("사무팀")).findFirst().orElseThrow();
            // 박요양은 지원팀도 겸임, 지원팀을 맨 앞으로, 한대표는 새 팀으로
            teamMemberRepository.save(new com.silverithm.vehicleplacementsystem.entity.CompanyTeamMember(
                    support.getId(), Long.valueOf(id.get("박요양"))));
            support.moveTo(-1);
            office.moveTo(10);
            teamRepository.save(support);
            teamRepository.save(office);
            var fresh = teamRepository.save(new com.silverithm.vehicleplacementsystem.entity.CompanyTeam(
                    companyId, "새벽팀", 11));
            teamMemberRepository.save(new com.silverithm.vehicleplacementsystem.entity.CompanyTeamMember(
                    fresh.getId(), Long.valueOf(id.get("한대표"))));
        });

        MentionTargetsDto targets = chatService.mentionTargets(roomId, id.get("김사무"));
        assertThat(targets.teams()).extracting("name").containsExactly("지원팀", "요양팀", "야간팀", "사무팀", "새벽팀");
        assertThat(targets.teams().get(0).members()).extracting("name").containsExactly("박요양", "정조리");
        assertThat(targets.teams().get(1).members()).extracting("name").containsExactly("박요양", "최팀장");
        assertThat(targets.teams().get(4).members()).extracting("name").containsExactly("한대표");

        // 새 팀도 부를 수 있다 — 팀 호출 알림도 그 팀 사람에게
        ChatMessageDTO sent = sendTask("김사무", "@새벽팀 문 잠금 확인");
        assertThat(sent.getTask()).isNotNull();
        assertThat(sent.getTask().teams()).containsExactly("새벽팀");
        assertThat(pushTo("한대표").getTitle()).endsWith("— 새벽팀에 업무를 올렸어요");
        // 겸임한 박요양은 지원팀 호출에도 요양팀 호출에도 불린다
        ChatMessageDTO support = sendTask("김사무", "@지원팀 식자재 확인");
        assertThat(support.getTask().teams()).containsExactly("지원팀");
        // 사무팀을 팀 없음으로 만들면(팀 지움) 더는 부를 수 없다
        new TransactionTemplate(txManager).executeWithoutResult(s ->
                teamRepository.findByCompanyIdOrderBySortOrderAscIdAsc(companyId).stream()
                        .filter(t -> t.getName().equals("사무팀")).forEach(t -> {
                            teamMemberRepository.deleteByTeamId(t.getId());
                            teamRepository.delete(t);
                        }));
        assertThat(send("최팀장", "@사무팀 서류").getTask()).isNull();
    }

    // ───────────── G 업무진행도와 끊김 없이 ─────────────

    private ChatTaskDto taskOf(Long messageId) {
        return chatService.getMessages(roomId, 0, 50, id.get("김사무")).stream()
                .filter(m -> m.getId().equals(messageId)).findFirst().orElseThrow().getTask();
    }

    private com.silverithm.vehicleplacementsystem.dto.WorkTaskDto.Input workInput(
            String content, Integer progress, java.time.LocalDate due, String... assignees) {
        return new com.silverithm.vehicleplacementsystem.dto.WorkTaskDto.Input(content, "HIGH", progress, due,
                List.of(assignees));
    }

    @Test
    @DisplayName("G1·2·ChatTaskDto — 업무진행도의 담당자 여럿·수행도·기한·중요도·짝 업무 id가 채팅 업무에 실린다. 둘째 담당자도 완료·전달할 수 있다")
    void g1MultipleAssigneesAndProgressVisible() {
        ChatMessageDTO sent = task("@요양팀 목욕 확인");
        Long workId = onlyWorkTask().getId();
        asWorkCaller("원장", true);
        java.time.LocalDate due = java.time.LocalDate.now().plusDays(3);
        workTaskService.update(workId, workInput("[요양팀] 목욕 확인", 60, due, id.get("박요양"), id.get("최팀장")));

        ChatTaskDto dto = taskOf(sent.getId());
        assertThat(dto.assignees()).extracting("id").containsExactly(id.get("박요양"), id.get("최팀장"));
        assertThat(dto.assignees()).extracting("name").containsExactly("박요양", "최팀장");
        assertThat(dto.progress()).isEqualTo(60);
        assertThat(dto.dueDate()).isEqualTo(due.toString());
        assertThat(dto.importance()).isEqualTo("HIGH");
        assertThat(dto.workTaskId()).isEqualTo(workId);
        assertThat(dto.assigneeId()).isEqualTo(id.get("박요양")); // 채팅이 기억하는 대표 한 명
        assertThat(dto.status()).isEqualTo("ASSIGNED");
        // 방송도 나간다
        assertThat(lastTaskUpdated().getMessage().getTask().progress()).isEqualTo(60);

        // 팀원이어도 담당자가 아닌 사람은 못 끝낸다 — 둘째 담당자는 끝낼 수 있다
        assertDenied(403, "담당자·요청한 사람·관리자만 완료할 수 있어요", () -> call(sent.getId(), "complete", "정조리", null));
        call(sent.getId(), "complete", "최팀장", null);
        assertThat(statusOf(sent.getId())).isEqualTo("DONE");
        assertThat(taskOf(sent.getId()).progress()).isEqualTo(100);
    }

    @Test
    @DisplayName("G1·13 업무진행도 담당자는 '내가 할게요'가 409(다른 사람이 맡음), 맡은 업무 전달은 둘째 담당자도 된다")
    void g13TakeConflictAndSecondAssigneeCanAssign() {
        ChatMessageDTO sent = task("@요양팀 목욕 확인");
        asWorkCaller("원장", true);
        workTaskService.update(onlyWorkTask().getId(), workInput("[요양팀] 목욕 확인", 0, null, id.get("박요양"), id.get("최팀장")));
        assertDenied(409, "박요양님이 이미 맡았어요", () -> call(sent.getId(), "take", "정조리", null));
        assertDenied(403, "담당자·요청한 사람·관리자만 전달할 수 있어요", () -> call(sent.getId(), "assign", "정조리", "한대표"));
        call(sent.getId(), "assign", "최팀장", "한대표");
        assertThat(taskOf(sent.getId()).assignees()).extracting("name").containsExactly("한대표");
    }

    @Test
    @DisplayName("G14 전달은 담당 교체 — 이전 담당자 모두에게 '넘겼어요'(누른 사람·받은 사람 제외)")
    void g14HandOverNotifiesAllPreviousAssignees() {
        ChatMessageDTO sent = task("@요양팀 목욕 확인");
        asWorkCaller("원장", true);
        workTaskService.update(onlyWorkTask().getId(), workInput("[요양팀] 목욕 확인", 0, null, id.get("박요양"), id.get("최팀장")));
        org.mockito.Mockito.clearInvocations(notificationService);

        call(sent.getId(), "assign", "김사무", "정조리");

        assertThat(taskOf(sent.getId()).assignees()).extracting("name").containsExactly("정조리");
        assertThat(pushTo("정조리").getTitle()).isEqualTo("김사무 — 업무를 맡겼어요");
        assertThat(pushTo("박요양").getTitle()).isEqualTo("김사무 — 업무를 정조리님에게 넘겼어요");
        assertThat(pushTo("최팀장").getTitle()).isEqualTo("김사무 — 업무를 정조리님에게 넘겼어요");
        assertThat(pushTo("김사무")).isNull();
    }

    @Test
    @DisplayName("G3 보낼 때 taskDueDate, 업무로 만들 때 dueDate가 짝 업무 기한이 된다 — 틀린 형식은 보낼 때 무시, 만들 때 400")
    void g3DueDate() {
        java.time.LocalDate due = java.time.LocalDate.now().plusDays(1);
        ChatMessageDTO sent = chatService.sendMessage(roomId, ChatMessageCreateRequest.builder()
                .senderId(id.get("김사무")).senderName("김사무").type("TEXT").content("@요양팀 내일까지 부탁해요")
                .asTask(true).taskDueDate(due.toString()).clientMessageId("due1").build());
        assertThat(sent.getTask().dueDate()).isEqualTo(due.toString());
        assertThat(onlyWorkTask().getDueDate()).isEqualTo(due);

        ChatMessageDTO bad = chatService.sendMessage(roomId, ChatMessageCreateRequest.builder()
                .senderId(id.get("김사무")).senderName("김사무").type("TEXT").content("@요양팀 날짜 이상")
                .asTask(true).taskDueDate("내일").clientMessageId("due2").build());
        assertThat(bad.getTask()).isNotNull();
        assertThat(bad.getTask().dueDate()).isNull();
        ChatMessageDTO far = chatService.sendMessage(roomId, ChatMessageCreateRequest.builder()
                .senderId(id.get("김사무")).senderName("김사무").type("TEXT").content("@요양팀 너무 먼 날짜")
                .asTask(true).taskDueDate("2999-01-01").clientMessageId("due3").build());
        assertThat(far.getTask().dueDate()).isNull();

        ChatMessageDTO later = send("김사무", "@요양팀 나중에 업무로");
        assertDenied(400, "기한 날짜를 다시 확인해 주세요", () -> chatService.changeTask(
                later.getId(), "make", id.get("김사무"), null, java.time.LocalDate.of(2999, 1, 1)));
        assertThat(taskRepository.findByMessageId(later.getId())).isEmpty();
        java.time.LocalDate d2 = java.time.LocalDate.now().plusDays(5);
        ChatMessageDTO made = chatService.changeTask(later.getId(), "make", id.get("김사무"), null, d2);
        assertThat(made.getTask().dueDate()).isEqualTo(d2.toString());
        assertThat(made.getTask().importance()).isEqualTo("NORMAL");
        // 기한 없이 만들면 null
        ChatMessageDTO nodue = send("김사무", "@요양팀 기한 없음");
        assertThat(chatService.changeTask(nodue.getId(), "make", id.get("김사무"), null).getTask().dueDate()).isNull();
    }

    @Test
    @DisplayName("G4 업무진행도에서 사람이 고친 내용은 채팅 글 수정이 덮어쓰지 않는다 — 안 고쳤으면 따라간다")
    void g4ContentGuard() {
        ChatMessageDTO sent = task("@요양팀 첫 글");
        edit(sent, "김사무", "@요양팀 고친 글");
        assertThat(onlyWorkTask().getContent()).isEqualTo("[요양팀] @요양팀 고친 글"); // 아직 사람 손이 안 닿았다

        asWorkCaller("원장", true);
        workTaskService.update(onlyWorkTask().getId(), workInput("목욕 3층부터, 오후까지", 0, null, id.get("박요양")));
        edit(sent, "김사무", "@요양팀 또 고친 글");
        assertThat(onlyWorkTask().getContent()).isEqualTo("목욕 3층부터, 오후까지");
        assertThat(taskRepository.findByMessageId(sent.getId()).orElseThrow().getTeams()).isEqualTo("요양팀");
    }

    @Test
    @DisplayName("G5 채팅에서 완료했다 되돌리면 완료하기 전 수행도(80%)로 돌아간다 — 모르면 0")
    void g5ReopenRestoresProgressFromChat() {
        ChatMessageDTO sent = task("@요양팀 목욕 확인");
        call(sent.getId(), "take", "박요양", null);
        asWorkCaller("박요양", false);
        workTaskService.updateProgress(onlyWorkTask().getId(), 80);

        call(sent.getId(), "complete", "박요양", null);
        assertThat(onlyWorkTask().getProgress()).isEqualTo(100);
        assertThat(taskRepository.findByMessageId(sent.getId()).orElseThrow().getProgressBeforeDone()).isEqualTo(80);
        call(sent.getId(), "reopen", "박요양", null);
        assertThat(onlyWorkTask().getProgress()).isEqualTo(80);
        assertThat(taskOf(sent.getId()).progress()).isEqualTo(80);
        assertThat(taskRepository.findByMessageId(sent.getId()).orElseThrow().getProgressBeforeDone()).isNull();

        // 처음부터 0이면 0
        call(sent.getId(), "complete", "박요양", null);
        call(sent.getId(), "reopen", "박요양", null);
        assertThat(onlyWorkTask().getProgress()).isEqualTo(80);
    }

    @Test
    @DisplayName("G5 업무진행도에서 100으로 올린 것도 직전 수행도를 기억한다 — 내릴 때는 거기서 정한 값이 남는다")
    void g5ProgressMemoryFromWorkSide() {
        ChatMessageDTO sent = task("@요양팀 목욕 확인");
        call(sent.getId(), "take", "박요양", null);
        Long workId = onlyWorkTask().getId();
        asWorkCaller("박요양", false);
        workTaskService.updateProgress(workId, 70);
        workTaskService.updateProgress(workId, 100);
        assertThat(taskRepository.findByMessageId(sent.getId()).orElseThrow().getProgressBeforeDone()).isEqualTo(70);

        call(sent.getId(), "reopen", "김사무", null); // 채팅에서 되돌림 → 70
        assertThat(onlyWorkTask().getProgress()).isEqualTo(70);

        workTaskService.updateProgress(workId, 100);
        workTaskService.updateProgress(workId, 30); // 업무진행도에서 내림 → 30 그대로
        assertThat(onlyWorkTask().getProgress()).isEqualTo(30);
        assertThat(statusOf(sent.getId())).isEqualTo("ASSIGNED");
        assertThat(taskRepository.findByMessageId(sent.getId()).orElseThrow().getProgressBeforeDone()).isNull();
    }

    @Test
    @DisplayName("G6 업무진행도 한 건 읽기 — 출처 방 이름과, 그 방 참가자인지(canOpenSourceChat)")
    void g6GetOneCarriesSourceRoom() {
        task("@요양팀 목욕 확인");
        Long workId = onlyWorkTask().getId();
        asWorkCaller("박요양", false);
        var view = workTaskService.get(workId);
        assertThat(view.id()).isEqualTo(workId);
        assertThat(view.sourceChatRoomName()).isEqualTo("전체방");
        assertThat(view.canOpenSourceChat()).isTrue();
        assertThat(workTaskService.list().get(0).sourceChatRoomName()).isEqualTo("전체방");

        asWorkCaller("이간호", false); // 같은 기관이지만 이 방에 없다
        var outsider = workTaskService.get(workId);
        assertThat(outsider.sourceChatRoomName()).isEqualTo("전체방");
        assertThat(outsider.canOpenSourceChat()).isFalse();

        assertDenied(404, "업무를 찾을 수 없습니다", () -> workTaskService.get(999999L));
    }

    @Test
    @DisplayName("G8 방에 없는 담당자에게는 채팅 알림 대신 업무진행도 알림 — 방에 있는 사람은 그대로 채팅 알림")
    void g8NonParticipantGetsWorkTaskPush() {
        ChatMessageDTO sent = task("@요양팀 목욕 확인");
        asWorkCaller("원장", true);
        workTaskService.update(onlyWorkTask().getId(), workInput("[요양팀] 목욕 확인", 0, null, id.get("이간호"), id.get("박요양")));
        org.mockito.Mockito.clearInvocations(notificationService, workNotifier);

        call(sent.getId(), "complete", "김사무", null); // 요청한 사람이 끝냄 → 담당자들에게 알림

        assertThat(pushTo("이간호")).isNull(); // 채팅 푸시는 가지 않는다
        assertThat(pushTo("박요양").getTitle()).isEqualTo("김사무 — 업무를 완료했어요");
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<WorkTaskNotifier.Message>> cap = ArgumentCaptor.forClass(List.class);
        verify(workNotifier, atLeastOnce()).sendAfterCommit(cap.capture());
        List<WorkTaskNotifier.Message> sentToWork = cap.getAllValues().stream().flatMap(List::stream).toList();
        assertThat(sentToWork).hasSize(1);
        assertThat(sentToWork.get(0).personId()).isEqualTo(id.get("이간호"));
        assertThat(sentToWork.get(0).title()).isEqualTo("김사무 — 업무를 완료했어요");
        assertThat(sentToWork.get(0).taskId()).isEqualTo(onlyWorkTask().getId());
    }

    @Test
    @DisplayName("G9 업무진행도에서 짝 업무를 지우면 DISMISSED, 보낸 사람이 '업무로 만들기'로 새 짝 업무와 되살린다")
    void g9DeletedWorkTaskCanBeRemade() {
        ChatMessageDTO sent = task("@요양팀 목욕 확인");
        asWorkCaller("원장", true);
        workTaskService.delete(onlyWorkTask().getId());
        ChatTaskDto dismissed = taskOf(sent.getId());
        assertThat(dismissed.status()).isEqualTo("DISMISSED");
        assertThat(dismissed.workTaskId()).isNull();

        ChatTaskDto revived = chatService.changeTask(sent.getId(), "make", id.get("김사무"), null).getTask();
        assertThat(revived.status()).isEqualTo("OPEN");
        assertThat(revived.workTaskId()).isEqualTo(onlyWorkTask().getId());
    }

    // ───────────── JSON ─────────────

    @Test
    @DisplayName("JSON 필드 이름이 약속과 같다")
    void jsonFieldNames() throws Exception {
        ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
        ChatMessageDTO sent = sendTask("김사무", "@요양팀 목욕 확인");
        ChatMessageDTO taken = chatService.changeTask(sent.getId(), "take", id.get("박요양"), null);

        JsonNode msg = mapper.readTree(mapper.writeValueAsString(taken));
        assertThat(msg.get("task").fieldNames()).toIterable().containsExactlyInAnyOrder(
                "id", "teams", "status", "assigneeId", "assigneeName", "assignedByName", "assignedAt",
                "completedById", "completedByName", "completedAt",
                "assignees", "progress", "dueDate", "importance", "workTaskId");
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
        ChatMessageDTO sent = sendTask("김사무", "@요양팀 목욕 확인");
        WorkTask work = onlyWorkTask();
        var view = new com.silverithm.vehicleplacementsystem.dto.WorkTaskDto.View(work.getId(), work.getContent(),
                work.getImportance(), work.getProgress(), null, List.of(), null, null, null, null, true, true,
                work.getSourceChatRoomId(), work.getSourceChatMessageId(), "전체방", true);
        JsonNode json = new ObjectMapper().registerModule(new JavaTimeModule())
                .readTree(new ObjectMapper().registerModule(new JavaTimeModule()).writeValueAsString(view));
        assertThat(json.get("sourceChatRoomId").asLong()).isEqualTo(roomId);
        assertThat(json.get("sourceChatMessageId").asLong()).isEqualTo(sent.getId());
    }
}
