package com.unispace.infrastructure.outbox;

import com.unispace.identity.application.AuthenticationStateService.AccessSession;
import com.unispace.notification.application.NotificationDestinations;
import com.unispace.notification.application.PushGateway;
import com.unispace.notification.application.PushTokenProtection;
import com.unispace.notification.persistence.PushEndpointStore;
import java.math.BigInteger;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class PushOutboxWorker {
    private final JdbcOutbox outbox;
    private final PushEndpointStore endpoints;
    private final PushTokenProtection protection;
    private final NotificationDestinations destinations;
    private final ObjectProvider<PushGateway> gateway;
    private final TransactionTemplate transaction;

    public PushOutboxWorker(JdbcOutbox outbox, PushEndpointStore endpoints, PushTokenProtection protection,
                            NotificationDestinations destinations, ObjectProvider<PushGateway> gateway,
                            PlatformTransactionManager manager) {
        this.outbox = outbox;
        this.endpoints = endpoints;
        this.protection = protection;
        this.destinations = destinations;
        this.gateway = gateway;
        this.transaction = new TransactionTemplate(manager);
    }

    @Transactional(propagation = Propagation.NEVER)
    public boolean processNext() {
        var provider = gateway.getIfAvailable();
        if (provider == null) return false;
        var claim = outbox.claimPush().orElse(null);
        if (claim == null) return false;
        try {
            deliver(provider, claim);
        } catch (IllegalArgumentException invalidEvent) {
            outbox.fail(claim, true);
        } catch (RuntimeException unavailable) {
            outbox.retryPush(claim, 0);
        }
        return true;
    }

    private void deliver(PushGateway provider, JdbcOutbox.Claim claim) {
        var event = claim.event();
        if (!"NOTIFICATION".equals(event.targetType())) throw new IllegalArgumentException();
        BigInteger notification = id(event.targetId());
        BigInteger device = id(event.deviceId());
        String revision = UUID.fromString(event.revision()).toString();
        var recipient = endpoints.delivery(notification, device, revision).orElse(null);
        if (recipient == null || destinations.resolve(new AccessSession(recipient.userId(), recipient.sessionId()),
                recipient.reference()).isEmpty()) {
            complete(claim);
            return;
        }
        if (!outbox.hasLease(claim)) return;
        var current = endpoints.delivery(notification, device, revision).orElse(null);
        if (current == null || !current.sessionId().equals(recipient.sessionId())) {
            complete(claim);
            return;
        }
        var result = provider.send(protection.decrypt(current.ciphertext(), device), current.reference());
        switch (result.outcome()) {
            case ACCEPTED -> complete(claim);
            case INVALID_TOKEN -> transaction.executeWithoutResult(status -> {
                if (outbox.complete(claim)) endpoints.revokeRevision(device, revision);
            });
            case RETRY -> outbox.retryPush(claim, result.retryAfterSeconds());
            case FAILED -> outbox.fail(claim, true);
        }
    }

    private void complete(JdbcOutbox.Claim claim) {
        transaction.executeWithoutResult(status -> outbox.complete(claim));
    }

    private static BigInteger id(String value) {
        if (value == null || !value.matches("[1-9][0-9]{0,19}")) throw new IllegalArgumentException();
        BigInteger id = new BigInteger(value);
        if (id.bitLength() > Long.SIZE) throw new IllegalArgumentException();
        return id;
    }
}
