package com.unispace.infrastructure.outbox;

import com.unispace.notification.application.NotificationOutbox;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class JdbcOutbox implements NotificationOutbox {
    private static final Logger log = LoggerFactory.getLogger(JdbcOutbox.class);
    static final int MAX_ATTEMPTS = 5;
    private static final int LEASE_SECONDS = 60;
    private static final int INITIAL_RETRY_SECONDS = 5;
    private static final String SELECT_EVENTS = """
            SELECT id,aggregate_type,aggregate_id,attempt_count,deduplication_key,
                   JSON_UNQUOTE(JSON_EXTRACT(payload,'$.recipientId')) AS recipient_id,
                   JSON_UNQUOTE(JSON_EXTRACT(payload,'$.kind')) AS kind,
                   payload->>'$.deviceId' AS device_id,payload->>'$.revision' AS revision
            FROM outbox_events WHERE event_type=? AND event_version=1 AND
            """;
    private static final String CURRENT_LEASE = """
            WHERE id=? AND status='PROCESSING' AND claimed_by=? AND claim_expires_at>UTC_TIMESTAMP(6)
            """;

    record Event(BigInteger id, String targetType, String targetId, int attempts, String recipientId, String kind,
                 String deduplicationKey, String deviceId, String revision) {}
    record Claim(Event event, String leaseToken) {}
    record ReviewIntent(BigInteger eventId, String recipient, boolean resolved) {}

    private final JdbcTemplate jdbc;

    public JdbcOutbox(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueue(UUID changeId, Notice notice) {
        String key = "inbox:" + changeId.toString() + ":" + notice.recipientId();
        String type = notice.kind().targetType();
        String target = notice.targetId().toString();
        String recipient = notice.recipientId().toString();
        String kind = notice.kind().name();
        jdbc.update("""
                INSERT INTO outbox_events (event_type,aggregate_type,aggregate_id,event_version,payload,status,
                                           attempt_count,next_attempt_at,deduplication_key,created_at)
                VALUES ('INBOX_NOTIFICATION',?,?,1,JSON_OBJECT('recipientId',?,'kind',?),'PENDING',
                        0,UTC_TIMESTAMP(6),?,UTC_TIMESTAMP(6))
                ON DUPLICATE KEY UPDATE id=outbox_events.id
                """, type, target, recipient, kind, key);
        // A duplicate is safe only when it represents the same committed business event.
        if (jdbc.queryForList("""
                SELECT id FROM outbox_events WHERE deduplication_key=? AND event_type='INBOX_NOTIFICATION'
                  AND event_version=1 AND aggregate_type=? AND aggregate_id=?
                  AND JSON_UNQUOTE(JSON_EXTRACT(payload,'$.recipientId'))=?
                  AND JSON_UNQUOTE(JSON_EXTRACT(payload,'$.kind'))=?
                FOR SHARE
                """, BigDecimal.class, key, type, target, recipient, kind).isEmpty()) {
            throw new ConflictingChangeException();
        }
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Optional<Claim> claimNext() {
        return claimNext("INBOX_NOTIFICATION");
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Optional<Claim> claimPush() { return claimNext("DEVICE_PUSH"); }

    private Optional<Claim> claimNext(String eventType) {
        var candidate = find(eventType, """
                status='PROCESSING' AND claim_expires_at<=UTC_TIMESTAMP(6)
                ORDER BY claim_expires_at,id LIMIT 1 FOR UPDATE SKIP LOCKED
                """);
        if (candidate.isPresent() && candidate.get().attempts() >= MAX_ATTEMPTS) {
            BigInteger id = candidate.get().id();
            jdbc.update("""
                    UPDATE outbox_events SET status='FAILED',claimed_by=NULL,claim_expires_at=NULL
                    WHERE id=?
                    """, new BigDecimal(id));
            log.warn("Outbox event {} exhausted its attempts after its lease expired", id);
            candidate = Optional.empty();
        }
        return candidate.or(() -> find(eventType, """
                status='PENDING' AND next_attempt_at<=UTC_TIMESTAMP(6)
                ORDER BY next_attempt_at,id LIMIT 1 FOR UPDATE SKIP LOCKED
                """)).map(this::claim);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public boolean complete(Claim claim) {
        return jdbc.update("""
                UPDATE outbox_events SET status='DONE',processed_at=UTC_TIMESTAMP(6),
                                         claimed_by=NULL,claim_expires_at=NULL
                """ + CURRENT_LEASE, new BigDecimal(claim.event().id()), claim.leaseToken()) == 1;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public boolean completeReview(Claim claim) {
        return jdbc.update("""
                UPDATE outbox_events SET status='DONE',processed_at=UTC_TIMESTAMP(6),
                    claimed_by=NULL,claim_expires_at=NULL,payload=JSON_SET(payload,'$.inboxReviewResolved',1)
                """ + CURRENT_LEASE, new BigDecimal(claim.event().id()), claim.leaseToken()) == 1;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public List<ReviewIntent> reviewIntents(Event event) {
        String key = event.deduplicationKey();
        String suffix = ":" + event.recipientId();
        if (key == null || !key.startsWith("inbox:") || !key.endsWith(suffix)) {
            throw new IllegalArgumentException("Invalid review intent key");
        }
        String change = UUID.fromString(key.substring(6, key.length() - suffix.length())).toString();
        return jdbc.query("""
                SELECT id,payload->>'$.recipientId' AS recipient,
                       status='DONE' AND payload->>'$.inboxReviewResolved'='1' AS resolved
                FROM outbox_events WHERE deduplication_key LIKE ?
                  AND event_type='INBOX_NOTIFICATION' AND event_version=1
                  AND aggregate_type=? AND aggregate_id=? AND payload->>'$.kind'=?
                ORDER BY id
                """, (row, index) -> new ReviewIntent(row.getBigDecimal(1).toBigIntegerExact(),
                        row.getString("recipient"), row.getBoolean("resolved")),
                "inbox:" + change + ":%", event.targetType(), event.targetId(), event.kind());
    }

    @Transactional
    public void fail(Claim claim, boolean permanent) {
        fail(claim, permanent, INITIAL_RETRY_SECONDS);
    }

    @Transactional
    public void retryPush(Claim claim, int minimumDelaySeconds) {
        fail(claim, false, Math.max(minimumDelaySeconds, 60 << claim.event().attempts()));
    }

    private void fail(Claim claim, boolean permanent, int minimumDelaySeconds) {
        int attempt = claim.event().attempts() + 1;
        boolean terminal = permanent || attempt >= MAX_ATTEMPTS;
        int delay = terminal ? 0 : Math.max(minimumDelaySeconds, INITIAL_RETRY_SECONDS << (attempt - 1));
        int updated = jdbc.update("""
                UPDATE outbox_events SET status=?,next_attempt_at=TIMESTAMPADD(SECOND,?,UTC_TIMESTAMP(6)),
                                         claimed_by=NULL,claim_expires_at=NULL
                """ + CURRENT_LEASE, terminal ? "FAILED" : "PENDING", delay,
                new BigDecimal(claim.event().id()), claim.leaseToken());
        if (updated == 1) {
            log.warn("Outbox event {} attempt {} {}", claim.event().id(), attempt,
                    terminal ? "failed permanently" : "failed and will retry");
        }
    }

    boolean hasLease(Claim claim) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM outbox_events " + CURRENT_LEASE + ")",
                Boolean.class, new BigDecimal(claim.event().id()), claim.leaseToken()));
    }

    private Optional<Event> find(String eventType, String eligibility) {
        return jdbc.query(SELECT_EVENTS + eligibility, rows -> rows.next() ? Optional.of(new Event(
                rows.getBigDecimal("id").toBigIntegerExact(), rows.getString("aggregate_type"),
                rows.getString("aggregate_id"), rows.getInt("attempt_count"),
                rows.getString("recipient_id"), rows.getString("kind"), rows.getString("deduplication_key"),
                rows.getString("device_id"), rows.getString("revision"))) : Optional.empty(), eventType);
    }

    private Claim claim(Event event) {
        // A new token on each claim also fences a previous attempt by the same worker.
        String token = UUID.randomUUID().toString();
        jdbc.update("""
                UPDATE outbox_events SET status='PROCESSING',attempt_count=attempt_count+1,claimed_by=?,
                                         claim_expires_at=TIMESTAMPADD(SECOND,?,UTC_TIMESTAMP(6))
                WHERE id=?
                """, token, LEASE_SECONDS, new BigDecimal(event.id()));
        return new Claim(event, token);
    }
}
