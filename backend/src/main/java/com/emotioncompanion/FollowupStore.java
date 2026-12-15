package com.emotioncompanion;

import static com.emotioncompanion.Followup.*;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class FollowupStore {
    private final JdbcTemplate sql;
    private final ChatMapper chat;
    private final AgreementProof proof;

    FollowupStore(JdbcTemplate sql, ChatMapper chat, AgreementProof proof) {
        this.sql = sql;
        this.chat = chat;
        this.proof = proof;
    }

    Settings settings(String owner) {
        return sql.query("""
                SELECT enabled, zone_id, quiet_start, quiet_end, daily_limit
                FROM followup_settings WHERE user_id = ?
                """, (row, ignored) -> new Settings(row.getBoolean(1), row.getString(2),
                row.getObject(3, LocalTime.class), row.getObject(4, LocalTime.class), row.getInt(5)), owner)
                .stream().findFirst().orElse(Settings.DEFAULT);
    }

    @Transactional
    Settings saveSettings(String owner, Settings settings) {
        settings.zone();
        settings.validateQuietHours();
        lockOwner(owner);
        Settings previous = settings(owner);
        if (settings.equals(previous)) return settings;
        sql.update("""
                INSERT INTO followup_settings(user_id, enabled, zone_id, quiet_start, quiet_end, daily_limit)
                VALUES (?,?,?,?,?,?) ON CONFLICT (user_id) DO UPDATE
                SET enabled=excluded.enabled, zone_id=excluded.zone_id, quiet_start=excluded.quiet_start,
                    quiet_end=excluded.quiet_end, daily_limit=excluded.daily_limit
                """, owner, settings.enabled(), settings.zoneId(), settings.quietStart(), settings.quietEnd(),
                settings.dailyLimit());
        // Recheck deferrals immediately after the user changes policy.
        sql.update("""
                UPDATE companion_agreement
                SET attempts=attempts - CASE WHEN lease_token IS NULL THEN 0 ELSE 1 END,
                    lease_token=NULL, lease_until=NULL, next_attempt_at=greatest(planned_at, now())
                WHERE user_id=? AND status='pending'
                """, owner);
        return settings;
    }

    SourceMessage source(String owner, String conversation, String message) {
        return sql.query("""
                SELECT m.text, m.created_at FROM chat_message m JOIN chat_turn t ON t.id=m.turn_id
                JOIN conversation c ON c.id=t.conversation_id
                WHERE c.user_id=? AND c.id=? AND m.id=? AND m.role='user'
                """, (row, ignored) -> new SourceMessage(row.getString(1), row.getTimestamp(2).toInstant()),
                owner, conversation, message).stream().findFirst().orElseThrow(FollowupStore::missing);
    }

    Domain.CompanionProfile companion(String owner) {
        var profile = chat.companion(owner);
        return profile == null ? new Domain.CompanionProfile("伴语", "gentle", "listen") : profile;
    }

    @Transactional
    Agreement confirm(String owner, String conversation, Confirm body, Instant now) {
        lockOwner(owner);
        if (chat.lockConversation(conversation, owner) == null) throw missing();
        source(owner, conversation, body.sourceMessageId());
        proof.require(owner, conversation, body.sourceMessageId(), body.proof(), now);
        if (!body.allowFollowup()) throw new ApiException(400, "followup_confirmation_required");
        Settings settings = settings(owner);
        if (!settings.enabled()) throw new ApiException(409, "followup_disabled");
        var existing = sql.query("""
                SELECT * FROM companion_agreement WHERE user_id=? AND source_message_id=?
                """, (row, ignored) -> agreement(row), owner, body.sourceMessageId());
        if (!existing.isEmpty()) return existing.getFirst();

        if (!settings.zoneId().equals(body.zoneId())) throw new ApiException(409, "followup_zone_changed");
        Instant planned = planned(body.localTime(), settings.zone(), now);
        if (body.contextMessageId() != null) source(owner, conversation, body.contextMessageId());
        Integer count = sql.queryForObject("SELECT count(*) FROM companion_agreement WHERE user_id=?",
                Integer.class, owner);
        if (count != null && count >= 200) throw new ApiException(409, "agreement_limit");
        String id = UUID.randomUUID().toString();
        sql.update("""
                INSERT INTO companion_agreement(id,user_id,conversation_id,source_message_id,context_message_id,
                    content,planned_at,zone_id,status,next_attempt_at)
                VALUES (?,?,?,?,?,?,?,?,'pending',?)
                """, id, owner, conversation, body.sourceMessageId(), body.contextMessageId(),
                body.content().strip(), timestamp(planned), body.zoneId(), timestamp(planned));
        return owned(owner, id, false);
    }

    List<Agreement> list(String owner, String filter) {
        String status = switch (filter) {
            case "all" -> "";
            case "pending" -> " AND status IN ('pending','paused')";
            case "completed" -> " AND status='completed'";
            default -> throw new ApiException(400, "invalid_request");
        };
        return sql.query("SELECT * FROM companion_agreement WHERE user_id=?" + status
                + " ORDER BY created_at DESC, id", (row, ignored) -> agreement(row), owner);
    }

    @Transactional
    Agreement edit(String owner, String id, Edit body, Instant now) {
        lockOwner(owner);
        Agreement item = owned(owner, id, true);
        if (List.of("completed", "canceled").contains(item.status())) throw invalidState();
        ZoneId zone = ZoneId.of(item.zoneId());
        boolean sameTime = body.localTime().equals(item.plannedAt().atZone(zone).toLocalDateTime());
        Instant planned = sameTime && !item.status().equals("failed") ? item.plannedAt() : planned(body.localTime(), zone, now);
        sql.update("""
                UPDATE companion_agreement SET content=?, planned_at=?, next_attempt_at=?, attempts=0,
                    status=?, lease_token=NULL, lease_until=NULL, updated_at=?
                WHERE id=?
                """, body.content().strip(), timestamp(planned), timestamp(planned),
                item.status().equals("paused") ? "paused" : "pending", timestamp(now), id);
        return owned(owner, id, false);
    }

    @Transactional
    Agreement action(String owner, String id, Action body, Instant now) {
        lockOwner(owner);
        Agreement item = owned(owner, id, true);
        String target = switch (body.action()) {
            case "pause" -> "paused";
            case "resume" -> "pending";
            case "cancel" -> "canceled";
            default -> throw new ApiException(400, "invalid_request");
        };
        if (target.equals(item.status())) return item;
        boolean allowed = switch (body.action()) {
            case "pause" -> item.status().equals("pending");
            case "resume" -> item.status().equals("paused");
            default -> List.of("pending", "paused", "failed").contains(item.status());
        };
        if (!allowed) throw invalidState();
        sql.update("""
                UPDATE companion_agreement SET status=?, lease_token=NULL, lease_until=NULL,
                    next_attempt_at=greatest(planned_at, ?), updated_at=?, canceled_at=?,
                    attempts=CASE WHEN lease_token IS NULL THEN attempts ELSE attempts-1 END
                WHERE id=?
                """, target, timestamp(now), timestamp(now), target.equals("canceled") ? timestamp(now) : null, id);
        return owned(owner, id, false);
    }

    @Transactional
    void delete(String owner, String id) {
        lockOwner(owner);
        if (sql.update("DELETE FROM companion_agreement WHERE user_id=? AND id=?", owner, id) != 1) {
            throw missing();
        }
    }

    List<Notice> unread(String owner) {
        return sql.query("""
                SELECT e.id,t.conversation_id,m.id,m.text,e.executed_at FROM followup_execution e
                JOIN chat_message m ON m.id=e.message_id JOIN chat_turn t ON t.id=m.turn_id
                WHERE e.user_id=? AND e.read_at IS NULL ORDER BY e.executed_at DESC,e.id LIMIT 100
                """, (row, ignored) -> new Notice(row.getString(1), row.getString(2), row.getString(3),
                row.getString(4), row.getTimestamp(5).toInstant()), owner);
    }

    void read(String owner, String id) {
        if (sql.update("""
                UPDATE followup_execution SET read_at=coalesce(read_at, now())
                WHERE user_id=? AND id=? AND message_id IS NOT NULL
                """, owner, id) != 1) throw missing();
    }

    List<Candidate> due(Instant now) {
        return sql.query("""
                SELECT a.id,a.user_id,a.conversation_id FROM companion_agreement a
                JOIN followup_settings s ON s.user_id=a.user_id AND s.enabled
                WHERE a.status='pending' AND a.next_attempt_at<=? AND (a.lease_until IS NULL OR a.lease_until<=?)
                ORDER BY a.next_attempt_at,a.id LIMIT 24
                """, (row, ignored) -> new Candidate(row.getString(1), row.getString(2), row.getString(3)),
                timestamp(now), timestamp(now));
    }

    @Transactional
    Claim claim(Candidate candidate, Instant now) {
        if (chat.lockOwner(candidate.owner()) == null) return null;
        Settings settings = settings(candidate.owner());
        if (!settings.enabled() || chat.lockConversation(candidate.conversation(), candidate.owner()) == null) return null;
        return sql.query("""
                SELECT content,context_message_id,attempts FROM companion_agreement
                WHERE id=? AND user_id=? AND status='pending' AND next_attempt_at<=?
                    AND (lease_until IS NULL OR lease_until<=?) FOR UPDATE
                """, (row, ignored) -> new Job(row.getString(1), row.getString(2), row.getInt(3)),
                candidate.id(), candidate.owner(), timestamp(now), timestamp(now))
                .stream().findFirst().map(job -> start(candidate, job, settings, now)).orElse(null);
    }

    private Claim start(Candidate candidate, Job job, Settings settings, Instant now) {
        if (job.attempts() >= 3) {
            fail(candidate.id(), job.attempts(), now);
            return null;
        }
        Instant deferred = deferredUntil(candidate, settings, now);
        if (deferred != null) {
            defer(candidate.id(), deferred, job.attempts());
            return null;
        }
        String token = UUID.randomUUID().toString();
        sql.update("""
                UPDATE companion_agreement SET attempts=attempts+1,lease_until=?,lease_token=?,updated_at=?
                WHERE id=?
                """, timestamp(now.plusSeconds(60)), token, timestamp(now), candidate.id());
        String context = job.contextId() == null ? "" : source(candidate.owner(), candidate.conversation(), job.contextId()).text();
        return new Claim(candidate, token, job.attempts() + 1,
                new GenerateInput(job.content(), context, companion(candidate.owner())));
    }

    @Transactional
    boolean deliver(Claim claim, String text, Instant now) {
        Candidate job = claim.job();
        if (chat.lockOwner(job.owner()) == null) return false;
        Settings settings = settings(job.owner());
        if (!settings.enabled() || chat.lockConversation(job.conversation(), job.owner()) == null
                || !hasLease(claim, now)) return false;
        Instant deferred = deferredUntil(job, settings, now);
        if (deferred != null) {
            defer(job.id(), deferred, claim.attempts() - 1);
            return false;
        }
        String message = UUID.randomUUID().toString();
        sql.update("""
                INSERT INTO chat_turn(id,conversation_id,client_message_id,status,created_at,deadline)
                VALUES (?,?,?,'completed',?,?)
                """, job.id(), job.conversation(), "followup:" + job.id(), timestamp(now), timestamp(now));
        sql.update("""
                INSERT INTO chat_message(id,turn_id,role,text,created_at) VALUES (?,?,'assistant',?,?)
                """, message, job.id(), text, timestamp(now));
        sql.update("""
                INSERT INTO followup_execution(id,agreement_id,user_id,message_id,executed_at,attempts)
                VALUES (?,?,?,?,?,?)
                """, job.id(), job.id(), job.owner(), message, timestamp(now), claim.attempts());
        sql.update("""
                UPDATE companion_agreement SET status='completed',lease_token=NULL,lease_until=NULL,updated_at=?
                WHERE id=?
                """, timestamp(now), job.id());
        chat.touchConversation(job.conversation());
        return true;
    }

    @Transactional
    void retry(Claim claim, Instant now) {
        if (chat.lockOwner(claim.job().owner()) == null) return;
        if (hasLease(claim, now)) fail(claim.job().id(), claim.attempts(), now);
    }

    private boolean hasLease(Claim claim, Instant now) {
        return !sql.queryForList("""
                SELECT id FROM companion_agreement
                WHERE id=? AND status='pending' AND lease_token=? AND lease_until>? FOR UPDATE
                """, String.class, claim.job().id(), claim.token(), timestamp(now)).isEmpty();
    }

    private void fail(String id, int attempts, Instant now) {
        sql.update("""
                UPDATE companion_agreement SET status=?,lease_token=NULL,lease_until=NULL,next_attempt_at=?,updated_at=?
                WHERE id=?
                """, attempts >= 3 ? "failed" : "pending", timestamp(now.plusSeconds(30L * attempts)),
                timestamp(now), id);
    }

    private void defer(String id, Instant until, int attempts) {
        sql.update("""
                UPDATE companion_agreement SET lease_token=NULL,lease_until=NULL,attempts=?,next_attempt_at=?
                WHERE id=?
                """, attempts, timestamp(until), id);
    }

    private Instant deferredUntil(Candidate candidate, Settings settings, Instant now) {
        var local = now.atZone(settings.zone());
        LocalTime start = settings.quietStart();
        LocalTime end = settings.quietEnd();
        LocalTime time = local.toLocalTime();
        var day = local.toLocalDate();
        if (start != null) {
            boolean overnight = start.isAfter(end);
            boolean afterStart = !time.isBefore(start);
            boolean beforeEnd = time.isBefore(end);
            if (overnight ? afterStart || beforeEnd : afterStart && beforeEnd) {
                var endDay = overnight && afterStart ? day.plusDays(1) : day;
                return endDay.atTime(end).atZone(local.getZone()).withLaterOffsetAtOverlap().toInstant();
            }
        }
        Instant midnight = day.plusDays(1).atStartOfDay(local.getZone()).toInstant();
        Integer sent = sql.queryForObject("""
                SELECT count(*) FROM followup_execution WHERE user_id=? AND executed_at>=? AND executed_at<?
                """, Integer.class, candidate.owner(), timestamp(day.atStartOfDay(local.getZone()).toInstant()),
                timestamp(midnight));
        if (sent != null && sent >= settings.dailyLimit()) return midnight;
        return chat.generating(candidate.conversation()) == null ? null : now.plusSeconds(10);
    }

    private Agreement owned(String owner, String id, boolean lock) {
        return sql.query("SELECT * FROM companion_agreement WHERE user_id=? AND id=?" + (lock ? " FOR UPDATE" : ""),
                (row, ignored) -> agreement(row), owner, id).stream().findFirst().orElseThrow(FollowupStore::missing);
    }

    private void lockOwner(String owner) {
        if (chat.lockOwner(owner) == null) throw missing();
    }

    private static Agreement agreement(ResultSet row) throws SQLException {
        Timestamp canceled = row.getTimestamp("canceled_at");
        return new Agreement(row.getString("id"), row.getString("conversation_id"), row.getString("content"),
                row.getTimestamp("planned_at").toInstant(), row.getString("zone_id"), row.getString("status"),
                row.getTimestamp("created_at").toInstant(), row.getTimestamp("updated_at").toInstant(),
                canceled == null ? null : canceled.toInstant());
    }

    private static Timestamp timestamp(Instant value) { return Timestamp.from(value); }
    private static ApiException missing() { return new ApiException(404, "not_found"); }
    private static ApiException invalidState() { return new ApiException(409, "agreement_state_conflict"); }
    private record Job(String content, String contextId, int attempts) {}
}
