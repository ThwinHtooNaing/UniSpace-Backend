package com.unispace.notification.persistence;

import com.unispace.notification.application.InboxDelivery;
import com.unispace.notification.application.NotificationOutbox.Notice;
import com.unispace.notification.application.PushGateway;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class JdbcInboxDelivery implements InboxDelivery {
    private final JdbcTemplate jdbc;
    private final NotificationStore notifications;
    private final ObjectProvider<PushGateway> gateway;

    public JdbcInboxDelivery(JdbcTemplate jdbc, NotificationStore notifications, ObjectProvider<PushGateway> gateway) {
        this.jdbc = jdbc;
        this.notifications = notifications;
        this.gateway = gateway;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void deliver(BigInteger outboxEventId, Notice notice) {
        if (!notifications.lockRecipient(notice.recipientId())) {
            throw new IllegalStateException("Inbox recipient no longer exists");
        }
        jdbc.update("""
                INSERT INTO notifications (user_id,event_key,category,notification_type,payload,created_at,expires_at,push_reference)
                SELECT ?,?,?,?,JSON_OBJECT('targetType',?,'targetId',?),UTC_TIMESTAMP(6),
                        DATE_ADD(UTC_TIMESTAMP(6), INTERVAL 90 DAY),UUID_TO_BIN(?)
                FROM outbox_events WHERE id=? AND created_at>UTC_TIMESTAMP(6)-INTERVAL 90 DAY
                ON DUPLICATE KEY UPDATE event_key=notifications.event_key
                """, new BigDecimal(notice.recipientId()), "outbox:" + outboxEventId, notice.kind().category(),
                notice.kind().name(), notice.kind().targetType(), notice.targetId().toString(),
                UUID.randomUUID().toString(), new BigDecimal(outboxEventId));
        if (gateway.getIfAvailable() == null) return;
        jdbc.update("""
                INSERT INTO outbox_events (event_type,aggregate_type,aggregate_id,event_version,payload,status,
                    attempt_count,next_attempt_at,deduplication_key,created_at)
                SELECT 'DEVICE_PUSH','NOTIFICATION',CAST(n.id AS CHAR),1,
                    JSON_OBJECT('deviceId',CAST(e.device_id AS CHAR),'revision',BIN_TO_UUID(e.revision)),
                    'PENDING',0,UTC_TIMESTAMP(6),CONCAT('push:',n.id,':',e.device_id,':',BIN_TO_UUID(e.revision)),UTC_TIMESTAMP(6)
                FROM notifications n JOIN trusted_devices d ON d.user_id=n.user_id AND d.revoked_at IS NULL
                JOIN device_push_endpoints e ON e.device_id=d.id AND e.revoked_at IS NULL
                JOIN notification_preferences p ON p.user_id=n.user_id AND p.push_enabled=1
                    AND p.category=IF(n.category='UPLOAD_UPDATES','FILE_ACTIVITIES',n.category)
                WHERE n.user_id=? AND n.event_key=? AND n.push_reference IS NOT NULL AND n.deleted_at IS NULL
                  AND n.created_at>UTC_TIMESTAMP(6)-INTERVAL 1 DAY
                ON DUPLICATE KEY UPDATE id=outbox_events.id
                """, new BigDecimal(notice.recipientId()), "outbox:" + outboxEventId);
    }
}
