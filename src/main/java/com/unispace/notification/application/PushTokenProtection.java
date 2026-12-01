package com.unispace.notification.application;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

@Component
public class PushTokenProtection {
    private static final int NONCE_LENGTH = 12;
    private final SecureRandom random = new SecureRandom();
    private final Environment environment;

    public PushTokenProtection(Environment environment) { this.environment = environment; }

    public byte[] digest(String token) {
        try {
            return hmac(key("unispace/push/digest/v1"), token.getBytes(StandardCharsets.US_ASCII));
        } catch (GeneralSecurityException | IllegalArgumentException failure) {
            throw unavailable();
        }
    }

    public byte[] encrypt(String token, BigInteger device) {
        byte[] nonce = new byte[NONCE_LENGTH];
        random.nextBytes(nonce);
        byte[] protectedBytes = crypt(Cipher.ENCRYPT_MODE, nonce, token.getBytes(StandardCharsets.US_ASCII), device);
        byte[] result = Arrays.copyOf(nonce, nonce.length + protectedBytes.length);
        System.arraycopy(protectedBytes, 0, result, nonce.length, protectedBytes.length);
        return result;
    }

    public String decrypt(byte[] encrypted, BigInteger device) {
        if (encrypted.length <= NONCE_LENGTH + 16) throw unavailable();
        return new String(crypt(Cipher.DECRYPT_MODE, Arrays.copyOf(encrypted, NONCE_LENGTH),
                Arrays.copyOfRange(encrypted, NONCE_LENGTH, encrypted.length), device), StandardCharsets.US_ASCII);
    }

    private byte[] crypt(int mode, byte[] nonce, byte[] message, BigInteger device) {
        try {
            var cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode, new SecretKeySpec(key("unispace/push/encryption/v1"), "AES"), new GCMParameterSpec(128, nonce));
            cipher.updateAAD(device.toString().getBytes(StandardCharsets.US_ASCII));
            return cipher.doFinal(message);
        } catch (GeneralSecurityException | IllegalArgumentException failure) {
            throw unavailable();
        }
    }

    private byte[] key(String purpose) throws GeneralSecurityException {
        byte[] key = Base64.getDecoder().decode(environment.getProperty("unispace.push.token-key", ""));
        if (key.length != 32) throw unavailable();
        return hmac(key, purpose.getBytes(StandardCharsets.US_ASCII));
    }

    private static byte[] hmac(byte[] key, byte[] data) throws GeneralSecurityException {
        var mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(data);
    }

    private static IllegalStateException unavailable() { return new IllegalStateException("Push token protection unavailable"); }
}
