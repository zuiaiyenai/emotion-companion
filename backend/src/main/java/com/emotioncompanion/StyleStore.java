package com.emotioncompanion;

import static com.emotioncompanion.StyleProfile.*;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Service
class StyleStore {
    private final JdbcTemplate sql;
    private final ChatMapper chat;
    private final ObjectMapper json;

    StyleStore(JdbcTemplate sql, ChatMapper chat, ObjectMapper json) {
        this.sql = sql;
        this.chat = chat;
        this.json = json;
    }

    @Transactional(readOnly = true)
    Library list(String owner) {
        var cards = sql.query("""
                SELECT * FROM communication_style WHERE user_id=? ORDER BY updated_at DESC,id
                """, (row, ignored) -> card(row), owner);
        var selection = sql.query("""
                SELECT style_id,paused FROM companion_style_selection WHERE user_id=?
                """, (row, ignored) -> new Selection(row.getString(1), row.getBoolean(2)), owner)
                .stream().findFirst().orElse(new Selection(null, false));
        return new Library(cards, selection);
    }

    @Transactional
    Card create(String owner, Save body) {
        requireConfirmed(body);
        lockOwner(owner);
        Integer count = sql.queryForObject("SELECT count(*) FROM communication_style WHERE user_id=?", Integer.class, owner);
        if (count != null && count >= 30) throw new ApiException(409, "style_limit");
        String id = UUID.randomUUID().toString();
        sql.update("""
                INSERT INTO communication_style(id,user_id,name,description,features,source,confirmed)
                VALUES (?,?,?,?,cast(? as jsonb),?,true)
                """, id, owner, cardText(body.name(), 32), cardText(body.description(), 240),
                json.writeValueAsString(body.features()), body.source().name());
        return owned(owner, id);
    }

    @Transactional
    Card update(String owner, String id, Save body) {
        requireConfirmed(body);
        lockOwner(owner);
        if (sql.update("""
                UPDATE communication_style SET name=?, description=?, features=cast(? as jsonb), source=?, updated_at=now()
                WHERE user_id=? AND id=?
                """, cardText(body.name(), 32), cardText(body.description(), 240),
                json.writeValueAsString(body.features()), body.source().name(), owner, id) != 1) throw missing();
        return owned(owner, id);
    }

    @Transactional
    void delete(String owner, String id) {
        lockOwner(owner);
        if (sql.update("DELETE FROM communication_style WHERE user_id=? AND id=?", owner, id) != 1) throw missing();
    }

    @Transactional
    Selection choose(String owner, Selection selection) {
        lockOwner(owner);
        if (selection.styleId() == null) {
            sql.update("DELETE FROM companion_style_selection WHERE user_id=?", owner);
            return new Selection(null, false);
        }
        owned(owner, selection.styleId());
        sql.update("""
                INSERT INTO companion_style_selection(user_id,style_id,paused) VALUES (?,?,?)
                ON CONFLICT (user_id) DO UPDATE SET style_id=excluded.style_id,paused=excluded.paused
                """, owner, selection.styleId(), selection.paused());
        return selection;
    }

    private Card owned(String owner, String id) {
        return sql.query("SELECT * FROM communication_style WHERE user_id=? AND id=?",
                (row, ignored) -> card(row), owner, id).stream().findFirst().orElseThrow(StyleStore::missing);
    }

    private Card card(ResultSet row) throws SQLException {
        return new Card(row.getString("id"), row.getString("name"), row.getString("description"),
                json.readValue(row.getString("features"), Features.class), Source.valueOf(row.getString("source")),
                row.getBoolean("confirmed"), row.getTimestamp("created_at").toInstant(),
                row.getTimestamp("updated_at").toInstant());
    }

    private void lockOwner(String owner) {
        if (chat.lockOwner(owner) == null) throw missing();
    }

    private static String cardText(String text, int limit) {
        String clean = StyleRedaction.redact(text);
        if (clean.length() > limit) throw new ApiException(400, "invalid_request");
        return clean;
    }

    private static void requireConfirmed(Save body) {
        if (!body.confirmed()) throw new ApiException(400, "style_confirmation_required");
    }

    private static ApiException missing() { return new ApiException(404, "not_found"); }
}
