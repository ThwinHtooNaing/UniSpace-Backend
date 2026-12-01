package com.unispace.acceptance;

import android.content.Context;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.AlgorithmParameters;
import java.security.KeyFactory;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPublicKeySpec;
import org.json.JSONObject;

final class SessionKeystoreChecks {
    private final Context context;

    SessionKeystoreChecks(Context context) { this.context = context; }

    String run() throws Exception {
        var vault = new DeviceVault(context);
        check(vault.preferences.getAll().isEmpty());
        var jwk = vault.enrollKey();
        check("EC".equals(jwk.getString("kty")) && "P-256".equals(jwk.getString("crv")) && jwk.length() == 4);
        byte[] x = DeviceVault.decode(jwk.getString("x"));
        byte[] y = DeviceVault.decode(jwk.getString("y"));
        check(x.length == 32 && y.length == 32);
        var parameters = AlgorithmParameters.getInstance("EC");
        parameters.init(new ECGenParameterSpec("secp256r1"));
        var publicKey = KeyFactory.getInstance("EC").generatePublic(new ECPublicKeySpec(
                new ECPoint(new BigInteger(1, x), new BigInteger(1, y)), parameters.getParameterSpec(ECParameterSpec.class)));
        byte[] payload = "offline-v1-device-challenge".getBytes(StandardCharsets.UTF_8);
        byte[] signed = DeviceVault.decode(new DeviceVault(context).sign(payload));
        var verifier = Signature.getInstance("SHA256withECDSA");
        verifier.initVerify(publicKey);
        verifier.update(payload);
        check(verifier.verify(signed));
        verifier.update("different-challenge".getBytes(StandardCharsets.UTF_8));
        check(!verifier.verify(signed));

        var fixture = new JSONObject().put("deviceId", "offline-device")
                .put("accessToken", "offline-access-fixture").put("refreshToken", "offline-refresh-fixture");
        vault.saveSession(fixture);
        try {
            String ciphertext = vault.preferences.getString("session", "");
            check(!ciphertext.isBlank() && !ciphertext.contains("offline-"));
            var reopened = new DeviceVault(context).loadSession();
            for (var fields = fixture.keys(); fields.hasNext();) {
                String field = fields.next();
                check(fixture.getString(field).equals(reopened.getString(field)));
            }
        } finally {
            new DeviceVault(context).clearSession();
        }
        check(vault.loadSession().length() == 0);
        return "PASS: Android Keystore P-256 proof verified with the exported JWK and failed for a different challenge\n"
                + "PASS: encrypted session reopened and cleared through a new vault instance\n";
    }

    private static void check(boolean valid) {
        if (!valid) throw new AssertionError("Offline Keystore check failed");
    }
}
