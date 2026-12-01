package com.unispace.audit.persistence;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Repository
public class AuthenticationAudit {
    public enum Event { PROVIDER_EXCHANGE, REGISTRATION_OTP, DEVICE_OTP, DEVICE_KEY_ENROLLMENT, DEVICE_PROOF,
        REFRESH_REPLAY, SIGN_OUT }
    public enum Outcome { ACCEPTED, REJECTED, REVOKED }

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;

    public AuthenticationAudit(JdbcTemplate jdbc, PlatformTransactionManager manager) {
        this.jdbc = jdbc;
        transaction = new TransactionTemplate(manager);
        transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public <T> T capture(Event event, BigInteger userId, Supplier<T> operation) {
        return capture(event, userId, null, operation);
    }

    public <T> T captureProvider(BigInteger userId, BigInteger challenge, Supplier<T> operation) {
        return capture(Event.PROVIDER_EXCHANGE, userId, challenge, operation);
    }

    private <T> T capture(Event event, BigInteger userId, BigInteger challenge, Supplier<T> operation) {
        T result;
        try {
            result = operation.get();
        } catch (RuntimeException failure) {
            recordAttempt(event, Outcome.REJECTED, userId, challenge);
            throw failure;
        }
        recordAttempt(event, Outcome.ACCEPTED, userId, challenge);
        return result;
    }

    private void recordAttempt(Event event, Outcome outcome, BigInteger userId, BigInteger challenge) {
        if (challenge == null) {
            record(event, outcome, userId, null);
        } else {
            record(event, outcome, userId, "AUTH_PROVIDER_CHALLENGE", challenge, "provider:" + challenge + ":" + outcome.name());
        }
    }

    public void record(Event event, Outcome outcome, BigInteger userId, BigInteger sessionId) {
        record(event, outcome, userId, sessionId == null ? "AUTHENTICATION" : "AUTH_SESSION", sessionId, null);
    }

    private void record(Event event, Outcome outcome, BigInteger userId, String targetType, BigInteger targetId,
                        String deduplicationKey) {
        try {
            transaction.executeWithoutResult(status -> jdbc.update("""
                    INSERT INTO audit_events (actor_user_id,action,target_type,target_id,details,correlation_id,
                                              occurred_at,retention_until,auth_dedup_key)
                    VALUES (?,?,?,?,JSON_OBJECT('outcome',?),?,UTC_TIMESTAMP(6),UTC_TIMESTAMP(6)+INTERVAL 365 DAY,?)
                    ON DUPLICATE KEY UPDATE id=audit_events.id
                    """, userId == null ? null : new BigDecimal(userId), "AUTH_" + event.name(),
                    targetType, targetId == null ? null : targetId.toString(), outcome.name(), UUID.randomUUID().toString(),
                    deduplicationKey));
        } catch (RuntimeException failure) {
            // The credential decision and any revocation have already committed.
            LoggerFactory.getLogger(AuthenticationAudit.class).error("Authentication audit write failed for {}", event);
        }
    }
}
