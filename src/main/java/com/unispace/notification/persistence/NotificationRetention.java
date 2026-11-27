package com.unispace.notification.persistence;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class NotificationRetention {
    public record Batch(BigInteger nextCursor, int removed) {}

    private final JdbcTemplate jdbc;

    public NotificationRetention(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Batch purgeBatch(BigInteger cursor, int limit) {
        if (cursor.signum() < 0 || cursor.bitLength() > Long.SIZE || limit < 1 || limit > 1000) {
            throw new IllegalArgumentException("Invalid notification cleanup bounds");
        }
        var after = new BigDecimal(cursor);
        // V1 has no expiry index. Bound each scan with an indexed window and revisit the table cyclically.
        List<BigDecimal> window = jdbc.queryForList("SELECT id FROM notifications WHERE id>? ORDER BY id LIMIT ?",
                BigDecimal.class, after, limit);
        if (window.isEmpty()) return new Batch(BigInteger.ZERO, 0);
        var last = window.getLast();
        int removed = jdbc.update("""
                DELETE FROM notifications WHERE id>? AND id<=?
                  AND created_at<=UTC_TIMESTAMP(6)-INTERVAL 90 DAY
                """, after, last);
        return new Batch(window.size() == limit ? last.toBigIntegerExact() : BigInteger.ZERO, removed);
    }
}
