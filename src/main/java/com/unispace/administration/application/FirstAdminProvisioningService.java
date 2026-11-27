package com.unispace.administration.application;

import com.unispace.administration.application.FirstAdminApprovalAuthority.Nomination;
import com.unispace.administration.persistence.FirstAdminGrantStore;
import com.unispace.audit.application.AuditWriter;
import com.unispace.audit.application.AuditWriter.OperatorAttribution;
import com.unispace.notification.application.NotificationOutbox;
import com.unispace.notification.application.NotificationOutbox.Kind;
import com.unispace.notification.application.NotificationOutbox.Notice;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnNotWebApplication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/** Operator workflow entry point with no HTTP binding or default approval authority. */
@Service
@ConditionalOnNotWebApplication
public class FirstAdminProvisioningService {
    public enum Result { GRANTED, ALREADY_RECORDED }

    private final ObjectProvider<FirstAdminApprovalAuthority> authorities;
    private final FirstAdminGrantStore store;
    private final FirstAdminCandidateCheck candidates;
    private final AuditWriter audit;
    private final NotificationOutbox notices;
    private final TransactionTemplate transaction;

    public FirstAdminProvisioningService(ObjectProvider<FirstAdminApprovalAuthority> authorities,
                                         FirstAdminGrantStore store, FirstAdminCandidateCheck candidates,
                                         AuditWriter audit, NotificationOutbox notices,
                                         PlatformTransactionManager manager) {
        this.authorities = authorities;
        this.store = store;
        this.candidates = candidates;
        this.audit = audit;
        this.notices = notices;
        transaction = new TransactionTemplate(manager);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    @Transactional(propagation = Propagation.NEVER)
    public Result provision(Nomination nomination) {
        var authority = authorities.getIfUnique();
        if (authority == null) throw new SecurityException("Trusted first Admin approval authority is unavailable");
        validate(nomination);
        var approved = authority.authorizeFirstAdmin(nomination)
                .orElseThrow(() -> new SecurityException("First Admin grant is not authorized"));
        var operator = approved.operator();
        if (operator == null || !validIdentity(operator.issuer()) || !validIdentity(operator.subject())) {
            throw new SecurityException("Authenticated operator attribution is required");
        }
        String email = normalizeDesignatedEmail(approved.designatedUniversityEmail());
        String digest = nominationDigest(nomination, email);
        var attribution = new OperatorAttribution(operator.issuer(), operator.subject(), nomination.changeReference());

        return transaction.execute(status -> commitGrant(nomination, email, digest, attribution));
    }

    private Result commitGrant(Nomination nomination, String email, String digest, OperatorAttribution operator) {
        // The guard serializes bootstrap and all future changes that affect the eligible Admin roster.
        var guard = store.lockGuard();
        UUID operationId = nomination.operationId();
        BigInteger userId = nomination.userId();
        if (guard.grantOperationId() != null) {
            if (operationId.toString().equals(guard.grantOperationId()) && userId.equals(guard.grantedUserId())
                    && audit.matchesFirstAdminProvisioned(operator, userId, operationId, digest)) {
                return Result.ALREADY_RECORDED;
            }
            throw new IllegalStateException("First Admin receipt requires operator review");
        }
        if (operationId.toString().equals(guard.seedOperationId())) {
            throw new IllegalStateException("Policy seed and first Admin require distinct operations");
        }
        if (store.adminAlreadyExists()) throw new IllegalStateException("Existing Admin roster requires operator review");

        BigInteger version = store.lockCandidate(userId).orElseThrow(FirstAdminProvisioningService::ineligible);
        if (!candidates.eligible(userId, nomination.sessionId(), email)) throw ineligible();
        if (store.hasMembership(userId)) throw new IllegalStateException("Channel membership must be resolved before grant");
        if (store.hasPendingRequests(userId)) throw new IllegalStateException("Pending requests must be resolved before grant");
        BigInteger committedVersion = version.add(BigInteger.ONE);
        if (committedVersion.bitLength() > Long.SIZE) throw new IllegalStateException("Role version cannot be advanced");

        store.grant(userId, version);
        audit.recordFirstAdminProvisioned(operator, userId, operationId, committedVersion, digest);
        store.recordReceipt(operationId, userId);
        notices.enqueue(operationId, new Notice(Kind.ROLE_CHANGED, userId, userId));
        return Result.GRANTED;
    }

    private static void validate(Nomination nomination) {
        if (nomination == null || nomination.operationId() == null || nomination.operationId().equals(new UUID(0, 0))
                || nomination.changeReference() == null || !nomination.changeReference().matches("[A-Za-z0-9][A-Za-z0-9./:_-]{0,127}")
                || !validId(nomination.userId()) || !validId(nomination.sessionId())) {
            throw new IllegalArgumentException("Invalid first Admin nomination");
        }
    }

    private static boolean validId(BigInteger id) {
        return id != null && id.signum() > 0 && id.bitLength() <= Long.SIZE;
    }

    private static boolean validIdentity(String value) {
        return value != null && value.length() <= 255 && !value.isBlank()
                && value.codePoints().noneMatch(Character::isISOControl);
    }

    private static String normalizeDesignatedEmail(String email) {
        if (email == null) throw new SecurityException("Approved university identity is required");
        String normalized = email.strip().toLowerCase(Locale.ROOT);
        int at = normalized.indexOf('@');
        if (at < 1 || at > 64 || !normalized.substring(at).equals("@rsu.ac.th")
                || normalized.codePoints().anyMatch(ch -> ch < 33 || ch > 126)) {
            throw new SecurityException("Approved university identity is required");
        }
        return normalized;
    }

    private static String nominationDigest(Nomination nomination, String email) {
        try {
            String canonical = "first-admin-v1\n" + nomination.userId() + "\n" + nomination.sessionId() + "\n" + email;
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("SHA-256 unavailable", unavailable);
        }
    }

    private static SecurityException ineligible() {
        return new SecurityException("Nominated account or authentication evidence is not eligible");
    }
}
