package com.unispace.infrastructure.outbox;

import com.unispace.administration.persistence.RoleAssignmentStore;
import com.unispace.notification.application.InboxDelivery;
import com.unispace.notification.application.InboxReviewRecipients;
import com.unispace.notification.application.NotificationOutbox.Kind;
import com.unispace.notification.application.NotificationOutbox.Notice;
import java.math.BigInteger;
import java.util.HashMap;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class OutboxWorker {
    private final JdbcOutbox outbox;
    private final InboxDelivery inbox;
    private final InboxReviewRecipients reviewRecipients;
    private final RoleAssignmentStore roles;
    private final TransactionTemplate transaction;

    public OutboxWorker(JdbcOutbox outbox, InboxDelivery inbox, InboxReviewRecipients reviewRecipients,
                        RoleAssignmentStore roles, PlatformTransactionManager transactions) {
        this.outbox = outbox;
        this.inbox = inbox;
        this.reviewRecipients = reviewRecipients;
        this.roles = roles;
        this.transaction = new TransactionTemplate(transactions);
        this.transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    /** Claim in one transaction, then commit the inbox write and acknowledgment together. */
    @Transactional(propagation = Propagation.NEVER)
    public boolean processNext() {
        var claimed = outbox.claimNext();
        if (claimed.isEmpty()) return false;
        var claim = claimed.get();
        Notice notice;
        try {
            notice = decode(claim.event());
        } catch (IllegalArgumentException malformed) {
            outbox.fail(claim, true);
            return true;
        }
        try {
            transaction.executeWithoutResult(status -> {
                boolean acknowledged;
                if (InboxReviewRecipients.requiresResolution(notice.kind())) {
                    deliverReview(claim, notice);
                    acknowledged = outbox.completeReview(claim);
                } else {
                    inbox.deliver(claim.event().id(), notice);
                    acknowledged = outbox.complete(claim);
                }
                if (!acknowledged) status.setRollbackOnly();
            });
        } catch (RuntimeException deliveryFailed) {
            outbox.fail(claim, false);
        }
        return true;
    }

    private void deliverReview(JdbcOutbox.Claim claim, Notice notice) {
        // Serialize logical fan-out and role mutations using the established administration guard.
        roles.lockGuard();
        var intents = outbox.reviewIntents(claim.event());
        if (intents.isEmpty()) throw new IllegalArgumentException("Missing review intent");
        if (intents.stream().anyMatch(JdbcOutbox.ReviewIntent::resolved)) return;
        var previousKeys = new HashMap<String, BigInteger>();
        intents.forEach(intent -> previousKeys.put(intent.recipient(), intent.eventId()));
        var fallback = intents.getFirst().eventId();
        for (var recipient : reviewRecipients.current(notice)) {
            inbox.deliver(previousKeys.getOrDefault(recipient.recipientId().toString(), fallback), recipient);
        }
    }

    private static Notice decode(JdbcOutbox.Event event) {
        if (event.kind() == null || event.recipientId() == null || event.recipientId().length() > 20) {
            throw new IllegalArgumentException("Invalid inbox payload");
        }
        var kind = Kind.valueOf(event.kind());
        if (!kind.targetType().equals(event.targetType()) || event.targetId() == null || event.targetId().length() > 20) {
            throw new IllegalArgumentException("Invalid inbox target");
        }
        return new Notice(kind, new BigInteger(event.recipientId()), new BigInteger(event.targetId()));
    }
}
