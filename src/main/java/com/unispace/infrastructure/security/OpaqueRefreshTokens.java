package com.unispace.infrastructure.security;

import com.unispace.identity.application.RefreshTokens;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

@Component
final class OpaqueRefreshTokens implements RefreshTokens {
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private final SecureRandom random = new SecureRandom();
    private final Environment settings;
    private volatile List<SecretKeySpec> keys;

    OpaqueRefreshTokens(Environment settings) {
        this.settings = settings;
    }

    @Override
    public String generate() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return ENCODER.encodeToString(bytes);
    }

    @Override
    public byte[] digest(String token) {
        validate(token);
        return digest(token, keys().getFirst());
    }

    @Override
    public List<byte[]> verificationDigests(String token) {
        validate(token);
        return keys().stream().map(key -> digest(token, key)).toList();
    }

    private static void validate(String token) {
        if (token == null || token.length() != 43) throw new IllegalArgumentException("Invalid refresh credential");
        byte[] bytes = Base64.getUrlDecoder().decode(token);
        if (!ENCODER.encodeToString(bytes).equals(token) || bytes.length != 32) {
            throw new IllegalArgumentException("Invalid refresh credential");
        }

    }

    private List<SecretKeySpec> keys() {
        var loaded = keys;
        if (loaded != null) return loaded;
        try {
            String legacy = settings.getProperty("unispace.auth.refresh.hmac.key", "");
            String active = settings.getProperty("unispace.auth.refresh.hmac.active-key", legacy);
            String previous = settings.getProperty("unispace.auth.refresh.hmac.verification-keys", "");
            var candidates = new ArrayList<SecretKeySpec>();
            candidates.add(key(active));
            if (!legacy.isEmpty()) candidates.add(key(legacy));
            if (!previous.isEmpty()) {
                for (String encoded : previous.split(",", -1)) candidates.add(key(encoded.strip()));
            }
            loaded = candidates.stream().distinct().toList();
            if (loaded.size() > 8 || candidates.size() > 9) throw new IllegalArgumentException();
            keys = loaded;
            return loaded;
        } catch (IllegalArgumentException unavailable) {
            throw new IllegalStateException("Refresh credential verification unavailable");
        }
    }

    private static SecretKeySpec key(String encoded) {
        byte[] value = Base64.getDecoder().decode(encoded);
        if (value.length < 32) throw new IllegalArgumentException();
        return new SecretKeySpec(value, "HmacSHA256");
    }

    private static byte[] digest(String token, SecretKeySpec key) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            return mac.doFinal(("unispace:refresh:v1\0" + token).getBytes(StandardCharsets.US_ASCII));
        } catch (GeneralSecurityException | IllegalArgumentException unavailable) {
            throw new IllegalStateException("Refresh credential verification unavailable");
        }
    }
}
