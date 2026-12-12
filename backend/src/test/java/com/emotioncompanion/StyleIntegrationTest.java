package com.emotioncompanion;

import static com.emotioncompanion.StyleProfile.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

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
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest(properties = {"spring.config.location=classpath:/application.yml",
        "spring.config.additional-location=", "spring.profiles.active=default", "companion.followup.scheduler-enabled=false"})
@EnabledIfEnvironmentVariable(named = "COMPANION_IT", matches = "true")
class StyleIntegrationTest {
    private static final Features FEATURES = new Features(Length.shortReply, 9, Tone.lively, Humor.light,
            Emotion.reflective, Comfort.listen, Advice.onlyAsked, Questions.rare, Cadence.brisk,
            Warmth.balanced, Happy.celebrate, Sad.giveSpace, List.of(Expression.acknowledge));

    @Autowired StyleStore styles;
    @Autowired StyleImports imports;
    @Autowired ChatStore chat;
    @Autowired StringRedisTemplate redis;
    @Autowired JdbcTemplate sql;
    private final String owner = UUID.randomUUID().toString();
    private final String other = UUID.randomUUID().toString();

    @BeforeEach
    void setup() {
        for (String id : List.of(owner, other)) {
            sql.update("INSERT INTO app_user(id,username,password_hash) VALUES (?,?,?)", id, id, "disabled-fixture");
        }
    }

    @AfterEach
    void cleanup() {
        for (String id : List.of(owner, other)) {
            sql.update("DELETE FROM conversation WHERE user_id=?", id);
            sql.update("DELETE FROM user_memory WHERE user_id=?", id);
            sql.update("DELETE FROM app_user WHERE id=?", id);
        }
    }

    @Test
    void importContainsOnlyRedactedTextRequiresConsentAndCanBeDeleted() {
        String raw = "甲同学：我叫测试甲，邮箱 linta@example.org，电话 00000000000，住址：示例街8号。今天好开心！";
        var preview = imports.prepare(owner, new ImportRequest(Source.txt, raw));
        assertTrue(preview.text().contains("今天好开心"));
        for (String privateText : List.of("甲同学", "测试甲", "linta@example.org", "00000000000", "示例街")) {
            assertFalse(preview.text().contains(privateText), privateText);
        }
        var key = "companion:style-import:" + owner + ":" + preview.id();
        assertTrue(redis.getExpire(key, TimeUnit.SECONDS) <= 600);
        assertFalse(redis.opsForValue().get(key).contains("linta@example.org"));
        assertEquals("style_consent_required", assertThrows(ApiException.class, () ->
                imports.consume(owner, preview.id(), new Consent(Permission.own, false))).code);
        assertEquals(404, assertThrows(ApiException.class, () ->
                imports.consume(other, preview.id(), new Consent(Permission.own, true))).status);
        assertEquals(404, assertThrows(ApiException.class, () -> imports.delete(other, preview.id())).status);
        imports.delete(owner, preview.id());
        assertNull(redis.opsForValue().get(key));
        assertEquals(404, assertThrows(ApiException.class, () ->
                imports.consume(owner, preview.id(), new Consent(Permission.authorized, true))).status);
        assertTrue(styles.list(owner).cards().isEmpty());
    }

    @Test
    void previewRequiresConfirmationAndRedactsProviderInput() {
        var agent = mock(AgentClient.class);
        var controller = new StyleController(styles, imports, agent, chat, mock(RateLimit.class),
                mock(jakarta.validation.Validator.class));
        var raw = "邮箱 review@example.org，验证码 123456。今天心情不错。";
        assertEquals("style_consent_required", assertThrows(ApiException.class,
                () -> controller.preview(() -> owner, new PreviewRequest(raw, FEATURES, false))).code);
        verifyNoInteractions(agent);
        controller.preview(() -> owner, new PreviewRequest(raw, FEATURES, true));
        var input = org.mockito.ArgumentCaptor.forClass(PreviewInput.class);
        verify(agent).compareStyles(input.capture());
        assertTrue(input.getValue().text().contains("今天心情不错"));
        assertFalse(input.getValue().text().contains("review@example.org"));
        assertFalse(input.getValue().text().contains("123456"));
    }

    @Test
    void anImportCanBeClaimedOnlyOnceAcrossThreads() throws Exception {
        var preview = imports.prepare(owner, new ImportRequest(Source.excerpt, "说短句。也会回应感受。"));
        var start = new CountDownLatch(1);
        java.util.concurrent.Callable<Boolean> take = () -> {
            start.await();
            try {
                assertEquals(preview.text(), imports.consume(owner, preview.id(), new Consent(Permission.authorized, true)).text());
                return true;
            } catch (ApiException error) {
                assertEquals(404, error.status);
                return false;
            }
        };
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(take);
            var b = pool.submit(take);
            start.countDown();
            assertNotEquals(a.get(5, TimeUnit.SECONDS), b.get(5, TimeUnit.SECONDS));
        }
        assertTrue(styles.list(owner).cards().isEmpty());
    }

    @Test
    void ownedCardsCanBeEditedPausedAndDeletedWithoutChangingProfileOrMemory() {
        var profile = new Domain.CompanionProfile("树芽", "gentle", "listen");
        chat.saveCompanion(owner, profile);
        chat.createMemory(owner, new Domain.MemoryCreate("我喜欢画画", null));
        String id = chat.createConversation(owner, "合成风格").id();
        var unconfirmed = new Save("简短", "", FEATURES, Source.description, false);
        assertEquals("style_confirmation_required",
                assertThrows(ApiException.class, () -> styles.create(owner, unconfirmed)).code);
        var body = new Save("简短", "回应有重点", FEATURES, Source.description, true);
        var card = styles.create(owner, body);
        assertEquals(0, styles.list(other).cards().size());
        assertEquals(404, assertThrows(ApiException.class, () -> styles.update(other, card.id(), body)).status);
        assertEquals(404, assertThrows(ApiException.class, () -> styles.choose(other, new Selection(card.id(), false))).status);
        assertEquals(404, assertThrows(ApiException.class, () -> styles.delete(other, card.id())).status);
        assertThrows(DataIntegrityViolationException.class, () -> sql.update(
                "INSERT INTO companion_style_selection VALUES (?,?,false)", other, card.id()));
        styles.choose(owner, new Selection(card.id(), false));
        var input = chat.preview(id, owner, "你好");
        assertEquals(FEATURES, input.style());
        assertEquals(profile, input.companion());
        assertEquals("我喜欢画画", input.memoryCandidates().getFirst().text());
        var change = new Save("修改后", "重新分析的描述", FEATURES, Source.excerpt, true);
        assertEquals(Source.excerpt, styles.update(owner, card.id(), change).source());
        styles.choose(owner, new Selection(card.id(), true));
        assertNull(chat.preview(id, owner, "你好").style());
        styles.choose(owner, new Selection(null, false));
        assertNull(styles.list(owner).selection().styleId());
        styles.choose(owner, new Selection(card.id(), false));
        styles.delete(owner, card.id());
        assertNull(styles.list(owner).selection().styleId());
        assertNull(chat.preview(id, owner, "你好").style());
    }
}
