package com.unispace.audit.persistence;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class AuditRetention {
    private final JdbcTemplate jdbc;

    public AuditRetention(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public int purgeBatch(int limit) {
        if (limit < 1 || limit > 1000) throw new IllegalArgumentException("Invalid audit cleanup batch size");
        return jdbc.update("""
                DELETE FROM audit_events WHERE retention_until<=UTC_TIMESTAMP(6)
                  AND occurred_at<=UTC_TIMESTAMP(6)-INTERVAL 365 DAY
                  AND (action NOT IN ('INITIAL_POLICY_SEEDED','FIRST_ADMIN_PROVISIONED') OR EXISTS (
                      SELECT 1 FROM operator_receipts WHERE kind=audit_events.action
                        AND operation_id=audit_events.correlation_id AND target_id=audit_events.target_id))
                ORDER BY retention_until,id LIMIT ?
                """, limit);
    }
}
