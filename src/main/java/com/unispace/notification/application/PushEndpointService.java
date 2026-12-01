package com.unispace.notification.application;

import com.unispace.identity.application.AuthenticationStateService;
import com.unispace.identity.application.AuthenticationStateService.AccessSession;
import com.unispace.identity.application.DeviceCryptography;
import com.unispace.notification.persistence.PushEndpointStore;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PushEndpointService {
    public record Challenge(String challengeId, String payload, int expiresInSeconds) {}
    public static class Conflict extends RuntimeException {}
    private final AuthenticationStateService auth;
    private final PushEndpointStore store;
    private final PushTokenProtection protection;

    public PushEndpointService(AuthenticationStateService auth, PushEndpointStore store, PushTokenProtection protection) {
        this.auth = auth;
        this.store = store;
        this.protection = protection;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Challenge challenge(AccessSession session, String token) {
        requireToken(token);
        requireDevice(session);
        UUID id = UUID.randomUUID();
        store.createChallenge(session.sessionId(), id, protection.digest(token));
        return new Challenge(id.toString(), Base64.getUrlEncoder().withoutPadding().encodeToString(payload(id, token)), 120);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void register(AccessSession session, String token, UUID challengeId, String signature) {
        requireToken(token);
        var device = requireDevice(session);
        byte[] digest = protection.digest(token);
        if (!DeviceCryptography.verifyStoredKey(device.key(), payload(challengeId, token), signature)
                || !store.consumeChallenge(session.sessionId(), challengeId, digest)) {
            throw new AccessDeniedException("Device proof was not confirmed");
        }
        try {
            if (!store.replace(session.userId(), device.id(), digest, protection.encrypt(token, device.id()))) {
                throw new Conflict();
            }
        } catch (DuplicateKeyException conflict) {
            throw new Conflict();
        }
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void revoke(AccessSession session) {
        store.revoke(requireDevice(session).id(), session.sessionId());
    }

    private PushEndpointStore.Device requireDevice(AccessSession session) {
        if (session == null || !store.lockUser(session.userId())
                || auth.lockAccessRole(session.userId(), session.sessionId()).isEmpty()) {
            throw new AccessDeniedException("Current device session required");
        }
        return store.device(session.sessionId());
    }

    private static void requireToken(String token) {
        if (token == null || !token.matches("[A-Za-z0-9_:.=-]{1,1536}")) throw new IllegalArgumentException();
    }

    private static byte[] payload(UUID id, String token) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII));
            return ("UniSpace/push-endpoint/v1\nREGISTER\n" + id + "\n" + HexFormat.of().formatHex(digest))
                    .getBytes(StandardCharsets.US_ASCII);
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("Push challenge unavailable");
        }
    }
}
