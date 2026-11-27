package com.unispace.acceptance;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import org.json.JSONObject;

final class DeviceVault {
    private static final String KEYSTORE = "AndroidKeyStore";
    private static final String DEVICE = "b10-device-p256";
    private static final String STATE = "b10-session-aes";
    private static final byte[] SESSION_AAD = "UniSpace B10 acceptance session v1".getBytes(StandardCharsets.US_ASCII);
    final SharedPreferences preferences;

    DeviceVault(Context context) {
        preferences = context.getSharedPreferences("acceptance", Context.MODE_PRIVATE);
    }

    JSONObject enrollKey() throws Exception {
        var keys = keys();
        AcceptanceApi.require(!keys.containsAlias(DEVICE), "Device key already exists for this run");
        var generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, KEYSTORE);
        generator.initialize(new KeyGenParameterSpec.Builder(DEVICE, KeyProperties.PURPOSE_SIGN)
                .setAlgorithmParameterSpec(new ECGenParameterSpec("secp256r1"))
                .setDigests(KeyProperties.DIGEST_SHA256).build());
        var point = ((ECPublicKey) generator.generateKeyPair().getPublic()).getW();
        return new JSONObject().put("kty", "EC").put("crv", "P-256")
                .put("x", coordinate(point.getAffineX())).put("y", coordinate(point.getAffineY()));
    }

    String sign(byte[] message) throws Exception {
        var key = (PrivateKey) keys().getKey(DEVICE, null);
        AcceptanceApi.require(key != null, "Acceptance device key unavailable");
        var signer = Signature.getInstance("SHA256withECDSA");
        signer.initSign(key);
        signer.update(message);
        return encode(signer.sign());
    }

    JSONObject loadSession() throws Exception {
        String state = preferences.getString("session", null);
        if (state == null) return new JSONObject();
        byte[] bytes = decode(state);
        var key = (SecretKey) keys().getKey(STATE, null);
        AcceptanceApi.require(key != null && bytes.length > 12, "Encrypted session is unavailable");
        var cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, bytes, 0, 12));
        cipher.updateAAD(SESSION_AAD);
        return new JSONObject(new String(cipher.doFinal(bytes, 12, bytes.length - 12), StandardCharsets.UTF_8));
    }

    void saveSession(JSONObject session) throws Exception {
        var key = (SecretKey) keys().getKey(STATE, null);
        if (key == null) {
            var generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE);
            generator.init(new KeyGenParameterSpec.Builder(STATE, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256).build());
            key = generator.generateKey();
        }
        var cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key);
        cipher.updateAAD(SESSION_AAD);
        byte[] iv = cipher.getIV();
        AcceptanceApi.require(iv.length == 12, "Unexpected AES-GCM nonce length");
        byte[] encrypted = cipher.doFinal(session.toString().getBytes(StandardCharsets.UTF_8));
        byte[] stored = Arrays.copyOf(iv, iv.length + encrypted.length);
        System.arraycopy(encrypted, 0, stored, iv.length, encrypted.length);
        commit(preferences.edit().putString("session", encode(stored)));
    }

    void clearSession() throws Exception {
        commit(preferences.edit().remove("session"));
    }

    static void commit(SharedPreferences.Editor edit) throws AcceptanceApi.CheckFailed {
        AcceptanceApi.require(edit.commit(), "Could not persist acceptance state");
    }

    private static KeyStore keys() throws Exception {
        var keys = KeyStore.getInstance(KEYSTORE);
        keys.load(null);
        return keys;
    }

    private static String coordinate(BigInteger value) throws Exception {
        byte[] bytes = value.toByteArray();
        AcceptanceApi.require(value.signum() >= 0 && (bytes.length <= 32 || (bytes.length == 33 && bytes[0] == 0)),
                "Unexpected P-256 coordinate");
        int length = Math.min(32, bytes.length);
        byte[] fixed = new byte[32];
        System.arraycopy(bytes, bytes.length - length, fixed, fixed.length - length, length);
        return encode(fixed);
    }

    static byte[] decode(String value) {
        return Base64.getUrlDecoder().decode(value);
    }

    private static String encode(byte[] value) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value);
    }
}
