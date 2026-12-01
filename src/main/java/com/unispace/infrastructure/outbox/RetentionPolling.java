package com.unispace.infrastructure.outbox;

import com.unispace.audit.persistence.AuditRetention;
import com.unispace.identity.persistence.PublicChallengeThrottle;
import com.unispace.notification.persistence.NotificationRetention;
import com.unispace.notification.persistence.PushEndpointStore;
import java.math.BigInteger;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@Profile("!test")
class RetentionPolling {
    private static final int BATCH_SIZE = 1000;
    private static final int POLL_MILLIS = 10_000;
    private final NotificationRetention notifications;
    private final AuditRetention audit;
    private final PublicChallengeThrottle challenges;
    private final PushEndpointStore pushEndpoints;
    private BigInteger notificationCursor = BigInteger.ZERO;

    RetentionPolling(NotificationRetention notifications, AuditRetention audit, PublicChallengeThrottle challenges,
                     PushEndpointStore pushEndpoints) {
        this.notifications = notifications;
        this.audit = audit;
        this.challenges = challenges;
        this.pushEndpoints = pushEndpoints;
    }

    @Scheduled(fixedDelay = POLL_MILLIS, initialDelay = POLL_MILLIS)
    void purgeNotifications() {
        notificationCursor = notifications.purgeBatch(notificationCursor, BATCH_SIZE).nextCursor();
    }

    @Scheduled(fixedDelay = POLL_MILLIS, initialDelay = POLL_MILLIS)
    void purgeAudit() {
        audit.purgeBatch(BATCH_SIZE);
    }

    @Scheduled(fixedDelay = POLL_MILLIS, initialDelay = POLL_MILLIS)
    void purgeChallenges() {
        challenges.purgeBatch();
        pushEndpoints.purgeChallenges();
    }
}
