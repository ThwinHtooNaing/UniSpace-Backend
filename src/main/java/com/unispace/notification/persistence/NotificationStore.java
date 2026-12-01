package com.unispace.notification.persistence;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@Transactional(propagation = Propagation.MANDATORY)
public class NotificationStore {
    private static final String LIVE = """
            expires_at>UTC_TIMESTAMP(6) AND created_at>UTC_TIMESTAMP(6)-INTERVAL 90 DAY
            """;
    private static final String VISIBLE = "deleted_at IS NULL AND " + LIVE;
    private static final String ITEM = """
            SELECT id,category,notification_type,created_at,read_at,
                   payload->>'$.targetType' AS target_type,payload->>'$.targetId' AS target_id
            FROM notifications WHERE user_id=? AND
            """;

    public record Item(BigInteger id, String category, String type, LocalDateTime createdAt, LocalDateTime readAt,
                       String targetType, String targetId) {}
    public record Preference(String category, Boolean pushEnabled) {}

    private final JdbcTemplate jdbc;

    public NotificationStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public boolean lockRecipient(BigInteger user) {
        return !jdbc.queryForList("SELECT id FROM users WHERE id=? FOR UPDATE", BigDecimal.class, number(user))
                .isEmpty();
    }

    public List<Item> list(BigInteger user, BigInteger before, int limit) {
        String cursor = before.signum() == 0 ? "" : " AND id<?";
        return jdbc.query(ITEM + VISIBLE + cursor + " ORDER BY id DESC LIMIT ?", (row, index) -> new Item(
                row.getBigDecimal("id").toBigIntegerExact(), row.getString("category"),
                row.getString("notification_type"), row.getObject("created_at", LocalDateTime.class),
                row.getObject("read_at", LocalDateTime.class), row.getString("target_type"), row.getString("target_id")),
                before.signum() == 0 ? new Object[]{number(user), limit} : new Object[]{number(user), number(before), limit});
    }

    public Optional<Item> find(BigInteger user, BigInteger id) {
        return findVisible(user, "id=?", number(id));
    }

    public Optional<Item> find(BigInteger user, UUID reference) {
        return findVisible(user, "push_reference=UUID_TO_BIN(?)", reference.toString());
    }

    private Optional<Item> findVisible(BigInteger user, String selector, Object value) {
        return jdbc.query(ITEM + VISIBLE + " AND " + selector, row -> row.next() ? Optional.of(new Item(
                row.getBigDecimal("id").toBigIntegerExact(), row.getString("category"), row.getString("notification_type"),
                row.getObject("created_at", LocalDateTime.class), row.getObject("read_at", LocalDateTime.class),
                row.getString("target_type"), row.getString("target_id"))) : Optional.empty(), number(user), value);
    }

    public long unread(BigInteger user) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM notifications WHERE user_id=? AND read_at IS NULL AND "
                + VISIBLE, Long.class, number(user));
    }

    public Optional<LocalDateTime> markRead(BigInteger user, BigInteger id) {
        jdbc.update("""
                UPDATE notifications SET read_at=UTC_TIMESTAMP(6)
                WHERE user_id=? AND id=? AND read_at IS NULL AND
                """ + VISIBLE, number(user), number(id));
        return jdbc.query("""
                SELECT read_at FROM notifications WHERE user_id=? AND id=? AND
                """ + VISIBLE, rows -> rows.next() ? Optional.of(rows.getObject(1, LocalDateTime.class))
                : Optional.empty(), number(user), number(id));
    }

    public int markAllRead(BigInteger user) {
        return jdbc.update("""
                UPDATE notifications SET read_at=UTC_TIMESTAMP(6)
                WHERE user_id=? AND read_at IS NULL AND
                """ + VISIBLE, number(user));
    }

    public boolean delete(BigInteger user, BigInteger id) {
        if (jdbc.update("""
                UPDATE notifications SET deleted_at=UTC_TIMESTAMP(6)
                WHERE user_id=? AND id=? AND
                """ + VISIBLE, number(user), number(id)) == 1) return true;
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM notifications WHERE user_id=? AND id=? AND deleted_at IS NOT NULL AND
                """ + LIVE + ")", Boolean.class, number(user), number(id)));
    }

    public List<Preference> preferences(BigInteger user) {
        return jdbc.query("SELECT category,push_enabled FROM notification_preferences WHERE user_id=?",
                (row, index) -> new Preference(row.getString(1), row.getBoolean(2)), number(user));
    }

    public void setPreference(BigInteger user, String category, boolean enabled) {
        jdbc.update("""
                INSERT INTO notification_preferences (user_id,category,push_enabled,updated_at)
                VALUES (?,?,?,UTC_TIMESTAMP(6)) AS requested
                ON DUPLICATE KEY UPDATE updated_at=IF(notification_preferences.push_enabled=requested.push_enabled,
                    notification_preferences.updated_at,requested.updated_at),push_enabled=requested.push_enabled
                """, number(user), category, enabled);
    }

    private static BigDecimal number(BigInteger id) {
        return new BigDecimal(id);
    }
}
