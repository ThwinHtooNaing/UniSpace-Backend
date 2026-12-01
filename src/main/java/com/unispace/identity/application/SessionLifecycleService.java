package com.unispace.identity.application;

import com.unispace.audit.persistence.AuthenticationAudit;
import com.unispace.identity.application.AuthenticationStateService.AccessSession;
import com.unispace.identity.persistence.SessionLifecycleRepository;
import com.unispace.identity.persistence.SessionLifecycleRepository.LockedSession;
import com.unispace.identity.persistence.SessionLifecycleRepository.Reference;
import com.unispace.notification.persistence.PushEndpointStore;
import java.security.MessageDigest;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class SessionLifecycleService {
    public enum Failure {
        REFRESH_INVALID, REFRESH_TOKEN_REUSED, SESSION_EXPIRED, SESSION_REVOKED, AUTHENTICATION_REQUIRED
    }

    public static final class Rejected extends RuntimeException {
        private final Failure failure;
        public Rejected(Failure failure) { this.failure = failure; }
        public Failure failure() { return failure; }
    }

    private record Located(Reference reference, byte[] digest) {}
    private record Authorized(Reference reference, LockedSession session, byte[] digest) {}
    private record CredentialDecision(Reference reference, Authorized current) {}
    private record Rotation(Reference reference, AuthenticatedSession session) {}

    private final SessionLifecycleRepository store;
    private final AuthenticationStateService auth;
    private final AccessTokenIssuer access;
    private final RefreshTokens tokens;
    private final AuthenticationAudit audit;
    private final PushEndpointStore pushEndpoints;
    private final TransactionTemplate transaction;

    public SessionLifecycleService(SessionLifecycleRepository store, AuthenticationStateService auth,
                                   AccessTokenIssuer access, RefreshTokens tokens, AuthenticationAudit audit,
                                   PushEndpointStore pushEndpoints,
                                   PlatformTransactionManager manager) {
        this.store = store;
        this.auth = auth;
        this.access = access;
        this.tokens = tokens;
        this.audit = audit;
        this.pushEndpoints = pushEndpoints;
        this.transaction = new TransactionTemplate(manager);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public AuthenticatedSession refresh(String credential) {
        var digests = digests(credential);
        var result = transaction.execute(status -> {
            var decision = authorizeRefresh(digests);
            return new Rotation(decision.reference(), decision.current() == null ? null : rotate(decision.current()));
        });
        if (result.session() == null) reportReplay(result.reference());
        return result.session();
    }

    public void signOut(AccessSession principal) {
        transaction.executeWithoutResult(status -> {
            var ref = new Reference(principal.userId(), principal.sessionId());
            var session = store.lock(ref).orElseThrow(() -> new Rejected(Failure.AUTHENTICATION_REQUIRED));
            requireCurrent(ref, session);
            revoke(new Authorized(ref, session, null));
        });
        audit.record(AuthenticationAudit.Event.SIGN_OUT, AuthenticationAudit.Outcome.REVOKED,
                principal.userId(), principal.sessionId());
    }

    public void signOutWithRefresh(String credential) {
        var digests = digests(credential);
        var decision = transaction.execute(status -> {
            var result = authorizeRefresh(digests);
            if (result.current() != null) revoke(result.current());
            return result;
        });
        if (decision.current() == null) reportReplay(decision.reference());
        audit.record(AuthenticationAudit.Event.SIGN_OUT, AuthenticationAudit.Outcome.REVOKED,
                decision.reference().userId(), decision.reference().sessionId());
    }

    private void reportReplay(Reference ref) {
        audit.record(AuthenticationAudit.Event.REFRESH_REPLAY, AuthenticationAudit.Outcome.REVOKED,
                ref.userId(), ref.sessionId());
        throw new Rejected(Failure.REFRESH_TOKEN_REUSED);
    }

    private CredentialDecision authorizeRefresh(List<byte[]> digests) {
        var located = digests.stream().flatMap(digest -> store.locate(digest)
                .map(ref -> new Located(ref, digest)).stream()).findFirst()
                .orElseThrow(() -> new Rejected(Failure.REFRESH_INVALID));
        var ref = located.reference();
        var digest = located.digest();
        var session = store.lock(ref).orElseThrow(() -> new Rejected(Failure.REFRESH_INVALID));
        // A waiter sees any committed rotation, including one that occurred after locate().
        if (store.consumed(ref.sessionId(), digest)) {
            if (!session.revoked() && !store.revokeFamily(ref)) {
                throw new IllegalStateException("Replay revocation was not confirmed");
            }
            return new CredentialDecision(ref, null);
        }
        if (!MessageDigest.isEqual(digest, HexFormat.of().parseHex(session.currentDigest()))) {
            throw new Rejected(Failure.REFRESH_INVALID);
        }
        requireCurrent(ref, session);
        return new CredentialDecision(ref, new Authorized(ref, session, digest));
    }

    private void requireCurrent(Reference ref, LockedSession session) {
        if (session.revoked() || session.deviceId() == null) throw new Rejected(Failure.SESSION_REVOKED);
        var now = store.now();
        if (!session.expiresAt().isAfter(now)) throw new Rejected(Failure.SESSION_EXPIRED);
        if (session.createdAt().isAfter(now) || auth.lockAccessRole(ref.userId(), ref.sessionId()).isEmpty()) {
            if (!session.expiresAt().isAfter(store.now())) throw new Rejected(Failure.SESSION_EXPIRED);
            throw new Rejected(Failure.SESSION_REVOKED);
        }
    }

    private AuthenticatedSession rotate(Authorized current) {
        var ref = current.reference();
        var now = store.now();
        var expires = now.plusDays(30);
        String replacement = tokens.generate();
        if (!store.rotate(ref, current.digest(), HexFormat.of().formatHex(tokens.digest(replacement)), now, expires)) {
            throw new Rejected(Failure.SESSION_EXPIRED);
        }
        String thumbprint = store.deviceThumbprint(ref, current.session().deviceId());
        return AuthenticatedSession.ready(DeviceCryptography.handle(HexFormat.of().parseHex(thumbprint)),
                access.issueAccess(ref.userId(), ref.sessionId()), replacement, expires.toInstant(ZoneOffset.UTC));
    }

    private void revoke(Authorized current) {
        var ref = current.reference();
        if (!store.revokeFamily(ref) || !store.revokeDevice(ref, current.session().deviceId())) {
            throw new IllegalStateException("Session and device revocation were not confirmed");
        }
        pushEndpoints.revoke(current.session().deviceId(), ref.sessionId());
    }

    private List<byte[]> digests(String credential) {
        try {
            return tokens.verificationDigests(credential);
        } catch (IllegalArgumentException invalid) {
            throw new Rejected(Failure.REFRESH_INVALID);
        }
    }
}
