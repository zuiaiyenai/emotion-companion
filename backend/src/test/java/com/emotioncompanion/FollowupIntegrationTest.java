package com.emotioncompanion;

import static com.emotioncompanion.Followup.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest(properties = {"spring.config.location=classpath:/application.yml",
        "spring.config.additional-location=", "spring.profiles.active=default",
        "companion.followup.scheduler-enabled=false"})
@EnabledIfEnvironmentVariable(named = "COMPANION_IT", matches = "true")
class FollowupIntegrationTest {
    private static final Instant NOW = Instant.parse("2030-01-05T12:00:00Z");
    private static final String SHANGHAI = "Asia/Shanghai";
    private static final String REPLY = "我是小树，来问问我们之前约好的事。你现在感觉怎么样？";
    @Autowired FollowupStore followups;
    @Autowired ChatStore chat;
    @Autowired JdbcTemplate sql;
    @Autowired AgreementProof proof;

    private final String owner = UUID.randomUUID().toString();
    private final String other = UUID.randomUUID().toString();
    private String conversation;

    @BeforeEach
    void createAccounts() {
        for (String id : List.of(owner, other)) {
            sql.update("INSERT INTO app_user(id,username,password_hash) VALUES (?,?,?)", id, id, "disabled-fixture");
        }
        conversation = chat.createConversation(owner, "约定测试").id();
        chat.saveCompanion(owner, new Domain.CompanionProfile("小树", "steady", "listen"));
    }

    @AfterEach
    void removeAccounts() {
        for (String id : List.of(owner, other)) {
            sql.update("DELETE FROM conversation WHERE user_id=?", id);
            sql.update("DELETE FROM app_user WHERE id=?", id);
        }
    }

    @Test
    void explicitPermissionAndServerProofAreRequiredBeforeInsertion() {
        var settings = enabled(3);
        assertFalse(followups.settings(owner).enabled());
        assertTrue(followups.list(owner, "all").isEmpty());
        followups.saveSettings(owner, settings);
        String source = message(conversation, owner, "明天问问我演讲怎么样");
        var body = confirmation(conversation, source, null, NOW.plusSeconds(60), SHANGHAI, false, NOW);
        assertEquals("followup_confirmation_required",
                assertThrows(ApiException.class, () -> followups.confirm(owner, conversation, body, NOW)).code);
        var fakeProof = new Confirm(source, null, "invalid", body.content(), body.localTime(), SHANGHAI, true);
        assertEquals("agreement_proposal_expired",
                assertThrows(ApiException.class, () -> followups.confirm(owner, conversation, fakeProof, NOW)).code);
        assertTrue(followups.list(owner, "all").isEmpty());

        var accepted = confirmation(conversation, source, null, NOW.plusSeconds(60), SHANGHAI, true, NOW);
        Agreement item = followups.confirm(owner, conversation, accepted, NOW);
        assertEquals("pending", item.status());
        assertEquals(item.id(), followups.confirm(owner, conversation, accepted, NOW).id());
        assertEquals(List.of(item), followups.list(owner, "pending"));
        assertEquals(1, sql.queryForObject("SELECT count(*) FROM companion_agreement WHERE id=?", Integer.class, item.id()));
    }

    @Test
    void bothAccountsAndTheSelectedMessageConversationAreEnforced() {
        followups.saveSettings(owner, enabled(3));
        followups.saveSettings(other, enabled(3));
        var ownMessage = message(conversation, owner, "请回访");
        var sibling = chat.createConversation(owner, "本账号的另一条会话").id();
        var foreign = chat.createConversation(other, "另一账号").id();
        for (var invalid : List.of(message(sibling, owner, "本账号的其他历史"), message(foreign, other, "其他账号历史"))) {
            var body = confirmation(conversation, ownMessage, invalid, NOW.plusSeconds(1), SHANGHAI, true, NOW);
            assertEquals(404, assertThrows(ApiException.class, () -> followups.confirm(owner, conversation, body, NOW)).status);
        }
        assertEquals(404, assertThrows(ApiException.class, () -> followups.source(other, conversation, ownMessage)).status);
        var item = create(ownMessage, null, NOW.plusSeconds(1));
        assertTrue(followups.list(other, "all").isEmpty());
        assertEquals(404, assertThrows(ApiException.class, () -> followups.delete(other, item.id())).status);
        assertEquals(404, assertThrows(ApiException.class,
                () -> followups.action(other, item.id(), new Action("cancel"), NOW)).status);
        assertEquals(404, assertThrows(ApiException.class, () -> followups.read(other, item.id())).status);
    }

    @Test
    void editRevokesAnInFlightClaimAndRunsOnlyAtTheNewTime() {
        followups.saveSettings(owner, enabled(3));
        var item = create(message(conversation, owner, "内容"), null, NOW.plusSeconds(1));
        var old = followups.claim(candidate(item), NOW.plusSeconds(1));
        assertNotNull(old);
        var updated = followups.edit(owner, item.id(), new Edit("改约聊演讲",
                local(NOW.plusSeconds(120), SHANGHAI)), NOW.plusSeconds(2));
        assertFalse(followups.deliver(old, REPLY, NOW.plusSeconds(3)));
        assertNull(followups.claim(candidate(item), NOW.plusSeconds(3)));
        var claim = followups.claim(candidate(item), updated.plannedAt());
        assertEquals("改约聊演讲", claim.input().content());
        assertTrue(followups.deliver(claim, REPLY, updated.plannedAt()));
    }

    @Test
    void pauseResumeCancelAndDeleteControlDueWork() {
        followups.saveSettings(owner, enabled(3));
        var item = create(message(conversation, owner, "暂停测试"), null, NOW.plusSeconds(1));
        var early = followups.claim(candidate(item), NOW.plusSeconds(1));
        followups.action(owner, item.id(), new Action("pause"), NOW.plusSeconds(2));
        assertFalse(followups.deliver(early, REPLY, NOW.plusSeconds(2)));
        assertNull(followups.claim(candidate(item), NOW.plusSeconds(3)));
        followups.action(owner, item.id(), new Action("resume"), NOW.plusSeconds(4));
        var resumed = followups.claim(candidate(item), NOW.plusSeconds(4));
        assertNotNull(resumed);
        var canceled = followups.action(owner, item.id(), new Action("cancel"), NOW.plusSeconds(5));
        assertNotNull(canceled.canceledAt());
        assertFalse(followups.deliver(resumed, REPLY, NOW.plusSeconds(6)));
        assertNull(followups.claim(candidate(item), NOW.plusSeconds(61)));
        followups.delete(owner, item.id());
        assertTrue(followups.list(owner, "all").isEmpty());
    }

    @Test
    void defaultOffAndSwitchOffRejectNewAgreementsAndDiscardInFlightResults() {
        String source = message(conversation, owner, "关掉回访后禁止创建");
        var body = confirmation(conversation, source, null, NOW.plusSeconds(1), SHANGHAI, true, NOW);
        assertEquals("followup_disabled",
                assertThrows(ApiException.class, () -> followups.confirm(owner, conversation, body, NOW)).code);
        followups.saveSettings(owner, enabled(3));
        var item = followups.confirm(owner, conversation, body, NOW);
        var claim = followups.claim(candidate(item), NOW.plusSeconds(1));
        followups.saveSettings(owner, Settings.DEFAULT);
        assertFalse(followups.due(NOW.plusSeconds(2)).contains(candidate(item)));
        assertFalse(followups.deliver(claim, REPLY, NOW.plusSeconds(2)));
        followups.saveSettings(owner, enabled(3));
        assertNotNull(followups.claim(candidate(item), NOW.plusSeconds(3)));
        assertFalse(followups.deliver(claim, REPLY, NOW.plusSeconds(4)));
    }

    @Test
    void localTimeUsesTheConfirmedZoneAndRejectsDstAmbiguity() {
        var zone = ZoneId.of("America/New_York");
        assertEquals("ambiguous_followup_time", assertThrows(ApiException.class,
                () -> planned(LocalDateTime.parse("2030-03-10T02:30"), zone, NOW)).code);
        assertEquals("ambiguous_followup_time", assertThrows(ApiException.class,
                () -> planned(LocalDateTime.parse("2030-11-03T01:30"), zone, NOW)).code);
        followups.saveSettings(owner, new Settings(true, zone.getId(), null, null, 1));
        String source = message(conversation, owner, "请在纽约时间明天跟进");
        var body = new Confirm(source, null, proof.issue(owner, conversation, source, NOW), "纽约时间",
                LocalDateTime.parse("2030-06-01T09:00"), zone.getId(), true);
        var item = followups.confirm(owner, conversation, body, NOW);
        assertEquals(Instant.parse("2030-06-01T13:00:00Z"), item.plannedAt());
        assertEquals(zone.getId(), item.zoneId());
    }

    @Test
    void multipleWorkersAndExpiredLeaseProduceExactlyOneChatMessageAndNotice() throws Exception {
        followups.saveSettings(owner, enabled(3));
        String context = message(conversation, owner, "用户明确关联的演讲开场");
        var item = create(message(conversation, owner, "回访问候"), context, NOW.plusSeconds(1));
        var first = followups.claim(candidate(item), NOW.plusSeconds(1));
        assertNotNull(first);
        assertEquals("用户明确关联的演讲开场", first.input().context());
        assertEquals("小树", first.input().companion().name());
        CountDownLatch start = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var attempt = (java.util.concurrent.Callable<Claim>) () -> {
                start.await();
                return followups.claim(candidate(item), NOW.plusSeconds(62));
            };
            var one = workers.submit(attempt);
            var two = workers.submit(attempt);
            start.countDown();
            var a = one.get(5, TimeUnit.SECONDS);
            var b = two.get(5, TimeUnit.SECONDS);
            assertTrue((a == null) ^ (b == null));
            var next = a == null ? b : a;
            assertFalse(followups.deliver(first, REPLY, NOW.plusSeconds(63)));
            assertTrue(followups.deliver(next, REPLY, NOW.plusSeconds(63)));
            assertFalse(followups.deliver(next, REPLY, NOW.plusSeconds(64)));
        }
        var notice = followups.unread(owner).getFirst();
        assertEquals(conversation, notice.conversationId());
        assertEquals(1, followups.unread(owner).size());
        assertEquals(1, chat.messages(conversation, owner, 30, 0).stream()
                .filter(m -> m.id().equals(notice.messageId()) && m.text().equals(REPLY)).count());
        assertTrue(followups.unread(other).isEmpty());
        followups.read(owner, notice.id());
        assertTrue(followups.unread(owner).isEmpty());
        assertEquals("completed", followups.list(owner, "completed").getFirst().status());
    }

    @Test
    void modelFailureRetriesPersistentlyThenDelivers() {
        followups.saveSettings(owner, enabled(3));
        var started = Instant.now().minusSeconds(5);
        var source = message(conversation, owner, "模型失败测试");
        var item = followups.confirm(owner, conversation,
                confirmation(conversation, source, null, started.plusSeconds(1), SHANGHAI, true, started), started);
        var agent = mock(AgentClient.class);
        var input = new GenerateInput(item.content(), "", new Domain.CompanionProfile("小树", "steady", "listen"));
        when(agent.generateFollowup(input)).thenThrow(new ApiException(502, "agent_failed")).thenReturn(REPLY);
        new FollowupScheduler(followups, agent).scan();
        assertTrue(followups.unread(owner).isEmpty());
        assertFalse(followups.due(Instant.now()).contains(candidate(item)));
        assertEquals(1, sql.queryForObject("SELECT attempts FROM companion_agreement WHERE id=?", Integer.class, item.id()));
        sql.update("UPDATE companion_agreement SET next_attempt_at=now()-interval '1 second' WHERE id=?", item.id());
        new FollowupScheduler(followups, agent).scan();
        verify(agent, times(2)).generateFollowup(input);
        assertEquals(1, followups.unread(owner).size());
        assertEquals(2, sql.queryForObject("SELECT attempts FROM followup_execution WHERE id=?", Integer.class, item.id()));
    }

    @Test
    void anOvernightQuietPeriodAndCalendarDayLimitDeferInsteadOfDelivering() {
        var quiet = new Settings(true, SHANGHAI, LocalTime.of(19, 0), LocalTime.of(7, 0), 1);
        followups.saveSettings(owner, quiet);
        var first = create(message(conversation, owner, "免打扰"), null, NOW.plusSeconds(1));
        var second = create(message(conversation, owner, "每日上限"), null, NOW.plusSeconds(2));
        assertNull(followups.claim(candidate(first), NOW.plusSeconds(10)));
        assertTrue(followups.unread(owner).isEmpty());
        assertFalse(followups.due(NOW.plusSeconds(60)).contains(candidate(first)));
        var end = Instant.parse("2030-01-05T23:00:00Z");
        assertTrue(followups.deliver(followups.claim(candidate(first), end), REPLY, end));
        followups.delete(owner, first.id());
        assertNull(followups.claim(candidate(second), end.plusSeconds(1)));
        assertEquals(1, followups.unread(owner).size());
        assertFalse(followups.due(end.plusSeconds(2)).contains(candidate(second)));
        var nextMorning = end.plusSeconds(86_400);
        assertTrue(followups.deliver(followups.claim(candidate(second), nextMorning), REPLY, nextMorning));
    }

    @Test
    void quotaIsRecheckedWhenTwoModelResponsesArriveForTheSameDay() {
        followups.saveSettings(owner, enabled(1));
        var first = create(message(conversation, owner, "第一件"), null, NOW.plusSeconds(1));
        var second = create(message(conversation, owner, "第二件"), null, NOW.plusSeconds(1));
        var one = followups.claim(candidate(first), NOW.plusSeconds(1));
        var two = followups.claim(candidate(second), NOW.plusSeconds(1));
        assertTrue(followups.deliver(one, REPLY, NOW.plusSeconds(2)));
        assertFalse(followups.deliver(two, REPLY, NOW.plusSeconds(2)));
        assertEquals(1, followups.unread(owner).size());
    }

    private String message(String conversation, String owner, String text) {
        var turn = chat.begin(conversation, owner, new Domain.Send(text, UUID.randomUUID().toString()));
        chat.complete(turn.id(), new Domain.AgentReply("测试回复", "chat", List.of()));
        return sql.queryForObject("SELECT id FROM chat_message WHERE turn_id=? AND role='user'", String.class, turn.id());
    }

    private Candidate candidate(Agreement item) { return new Candidate(item.id(), owner, item.conversationId()); }
    private LocalDateTime local(Instant time, String zone) { return LocalDateTime.ofInstant(time, ZoneId.of(zone)); }
    private Settings enabled(int limit) { return new Settings(true, SHANGHAI, null, null, limit); }

    private Confirm confirmation(String conversation, String source, String context, Instant time,
                                 String zone, boolean allow, Instant now) {
        return new Confirm(source, context, proof.issue(owner, conversation, source, now), "聊聊演讲",
                local(time, zone), zone, allow);
    }

    private Agreement create(String source, String context, Instant time) {
        return followups.confirm(owner, conversation, confirmation(conversation, source, context, time, SHANGHAI,
                true, NOW), NOW);
    }
}
