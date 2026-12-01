package com.unispace.acceptance;

import static com.unispace.acceptance.AcceptanceApi.require;

import android.util.Log;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.json.JSONObject;

final class AcceptanceJourney {
    enum Stage { SETUP, PROFILE, OTP, ENROLLMENT, RESTART, ROTATE, TRUSTED_RETURN, SIGN_OUT, COMPLETE, STOPPED }

    private static final String PROCESS = UUID.randomUUID().toString();
    private static final String DEVICE = "/auth/device-challenges";
    private static final String PROFILE = "/me/profile";
    private static final String REFRESH = "/auth/refresh";
    private final DeviceVault vault;
    private AcceptanceApi api;
    private String flow;
    private String otpChallenge;

    AcceptanceJourney(DeviceVault vault) { this.vault = vault; }

    Stage stage() {
        Stage saved = Stage.valueOf(vault.preferences.getString("stage", Stage.SETUP.name()));
        if ((saved == Stage.PROFILE || saved == Stage.OTP || saved == Stage.ENROLLMENT) && flow == null) {
            return Stage.STOPPED;
        }
        return saved;
    }

    void setCertificate(byte[] certificate) throws Exception {
        require(stage() == Stage.SETUP, "Certificate is locked after Google sign-in starts");
        var selected = new AcceptanceApi(certificate);
        var encoding = java.util.Base64.getUrlEncoder().withoutPadding();
        DeviceVault.commit(vault.preferences.edit().putString("certificate", encoding.encodeToString(certificate)));
        api = selected;
    }

    String checkHttps() throws Exception {
        api().expect("GET", PROFILE, null, null, 401, "AUTHENTICATION_REQUIRED");
        return "Trusted HTTPS · anonymous profile denied (401)";
    }

    static final class GoogleRequest {
        final boolean returning;
        final String nonce;
        final String challenge;
        final String mismatch;

        GoogleRequest(boolean returning, String nonce, String challenge, String mismatch) {
            this.returning = returning;
            this.nonce = nonce;
            this.challenge = challenge;
            this.mismatch = mismatch;
        }
    }

    GoogleRequest beginGoogle(String clientId) throws Exception {
        Stage stage = stage();
        boolean returning = stage == Stage.TRUSTED_RETURN;
        require(stage == Stage.SETUP || returning, "Google sign-in is unavailable at this step");
        require(clientId.matches("[A-Za-z0-9_-]+\\.apps\\.googleusercontent\\.com"), "Enter the approved Web client ID");
        require(!returning || clientId.equals(vault.preferences.getString("audience", "")), "Web client ID differs from first sign-in");
        checkHttps();
        DeviceVault.commit(vault.preferences.edit().putString("audience", clientId).putString("stage", Stage.STOPPED.name()));
        var challenge = issueGoogleChallenge();
        String mismatch = returning ? null : field(issueGoogleChallenge(), "challengeId");
        return new GoogleRequest(returning, field(challenge, "nonce"), field(challenge, "challengeId"), mismatch);
    }

    void finishGoogle(GoogleRequest request, String idToken) throws Exception {
        if (!request.returning) {
            exchange("NONCE_MISMATCH", request.mismatch, idToken, 401, "AUTH_NONCE_MISMATCH");
            var result = exchange("ONBOARDING", request.challenge, idToken, 200, null);
            exchange("REPLAY", request.challenge, idToken, 401, "AUTH_CHALLENGE_INVALID_OR_EXPIRED");
            require("ONBOARDING_REQUIRED".equals(result.getString("status")), "Expected a fresh provisional Student");
            flow = field(result, "flowToken");
            api().expect("GET", "/me/onboarding", flow, null, 200, null);
            api().expect("GET", PROFILE, flow, null, 403, "ACCESS_DENIED");
            advance(Stage.PROFILE);
            return;
        }
        var account = exchange("TRUSTED_RETURN", request.challenge, idToken, 200, null);
        require("ACTIVE".equals(account.getString("accountStatus")), "Expected the returning active Student");
        var former = vault.loadSession();
        String deviceId = field(former, "deviceId");
        flow = field(account, "flowToken");
        var challenge = api().expect("POST", DEVICE, flow, json("deviceId", deviceId), 201, null);
        require("DEVICE_PROOF_REQUIRED".equals(challenge.getString("nextAction")), "Expected proof for the existing trusted key");
        var session = prove(challenge, false);
        require(deviceId.equals(field(session, "deviceId")), "Returning proof changed device identity");
        saveAuthenticated(session);
        api().expect("GET", PROFILE, field(session, "accessToken"), null, 200, null);
        advance(Stage.SIGN_OUT);
    }

    String issueOtp(String first, String last, String student, String email) throws Exception {
        require(stage() == Stage.PROFILE, "OTP send is unavailable at this step");
        require(!first.isBlank() && !last.isBlank() && !student.isBlank() && email.contains("@"), "Enter the approved test profile and inbox");
        var profile = new JSONObject().put("firstName", first).put("lastName", last).put("studentId", student);
        api().expect("PUT", "/me/onboarding/profile", flow, profile, 200, null);
        advance(Stage.STOPPED);
        var sent = api().expect("POST", "/me/university-email/challenges", flow, json("email", email), 201, null);
        otpChallenge = field(sent, "challengeId");
        advance(Stage.OTP);
        return "Registration OTP accepted by server (201) · confirm delivery in the approved inbox";
    }

    String verifyOtp(String code) throws Exception {
        require(stage() == Stage.OTP && otpChallenge != null, "OTP verification is unavailable at this step");
        require(code.matches("[0-9]{6}"), "Enter the six-digit registration code");
        advance(Stage.STOPPED);
        var result = api().expect("POST", "/me/university-email/verify", flow,
                json("challengeId", otpChallenge).put("code", code), 200, null);
        otpChallenge = null;
        require(result.getBoolean("emailVerified") && "ACTIVE".equals(result.getString("accountStatus"))
                        && "DEVICE_KEY_REGISTRATION_REQUIRED".equals(result.getString("nextAction")),
                "OTP verification did not grant initial key enrollment");
        advance(Stage.ENROLLMENT);
        return "Registration verified (200) · stop SMTP on the isolated API before device enrollment";
    }

    String enroll() throws Exception {
        require(stage() == Stage.ENROLLMENT, "Enrollment is unavailable at this step");
        advance(Stage.STOPPED);
        var enrollment = api().expect("POST", DEVICE, flow, new JSONObject(), 201, null);
        require("DEVICE_KEY_REGISTRATION_REQUIRED".equals(enrollment.getString("nextAction")), "Expected initial enrollment without a new OTP");
        String id = handle(enrollment, "e_");
        var challenge = api().expect("POST", DEVICE + "/" + id + "/register-key", flow,
                json("publicKeyJwk", vault.enrollKey()), 200, null);
        var session = prove(challenge, true);
        saveAuthenticated(session);
        api().expect("GET", PROFILE, field(session, "accessToken"), null, 200, null);
        DeviceVault.commit(vault.preferences.edit().putString("enrollmentProcess", PROCESS).putString("stage", Stage.RESTART.name()));
        return "Initial P-256 enrollment passed · wrong signature and repeated proof denied · restart API and app";
    }

    String restore() throws Exception {
        require(stage() == Stage.RESTART, "Session restoration is unavailable at this step");
        require(!PROCESS.equals(vault.preferences.getString("enrollmentProcess", "")), "Force-stop and reopen the APK first");
        api().expect("GET", PROFILE, field(vault.loadSession(), "accessToken"), null, 200, null);
        advance(Stage.ROTATE);
        return "Encrypted session restored in a new Android process · protected profile returned 200";
    }

    String rotateAndCheckRevocation() throws Exception {
        require(stage() == Stage.ROTATE, "Rotation is unavailable at this step");
        advance(Stage.STOPPED);
        var initial = vault.loadSession();
        String device = field(initial, "deviceId");
        String spent = field(initial, "refreshToken");
        var first = rotate(device, spent);
        var second = rotate(device, field(first, "refreshToken"));
        api().expect("GET", PROFILE, field(second, "accessToken"), null, 200, null);
        api().expect("POST", REFRESH, null, json("refreshToken", spent), 401, "REFRESH_TOKEN_REUSED");
        checkRevoked(second);
        vault.saveSession(json("deviceId", device));
        advance(Stage.TRUSTED_RETURN);
        return "Two rotations passed · consumed refresh denied · latest family credentials revoked";
    }

    String signOut() throws Exception {
        require(stage() == Stage.SIGN_OUT, "Sign-out is unavailable at this step");
        advance(Stage.STOPPED);
        var session = vault.loadSession();
        api().expect("POST", "/auth/sign-out", field(session, "accessToken"), null, 204, null);
        checkRevoked(session);
        vault.clearSession();
        advance(Stage.COMPLETE);
        return "Sign-out confirmed (204) · access and refresh denied · acceptance journey complete";
    }

    private JSONObject issueGoogleChallenge() throws Exception {
        return api().expect("POST", "/auth/challenges", null, json("provider", "GOOGLE"), 201, null);
    }

    private JSONObject exchange(String step, String challenge, String token, int status, String code) throws Exception {
        var proof = json("provider", "GOOGLE").put("challengeId", challenge).put("idToken", token);
        Log.i("B10GoogleExchange", step + " STARTED");
        try {
            var response = api().expect("POST", "/auth/provider-exchange", null, proof, status, code);
            Log.i("B10GoogleExchange", step + " CHECKED " + status + (code == null ? "" : " " + code));
            return response;
        } catch (Exception failure) {
            Log.w("B10GoogleExchange", step + " STOPPED " + failure.getClass().getSimpleName());
            throw failure;
        }
    }

    private JSONObject prove(JSONObject challenge, boolean checkNegative) throws Exception {
        String path = DEVICE + "/" + handle(challenge, "p_") + "/verify-proof";
        if (checkNegative) {
            String wrong = vault.sign("UniSpace B10 proof rejection check".getBytes(StandardCharsets.US_ASCII));
            api().expect("POST", path, flow, json("signature", wrong), 400, "DEVICE_SIGNATURE_INVALID");
        }
        String signature = vault.sign(DeviceVault.decode(field(challenge, "payloadToSign")));
        var proof = json("signature", signature);
        var session = api().expect("POST", path, flow, proof, 200, null);
        if (checkNegative) api().expect("POST", path, flow, proof, 401, null);
        flow = null;
        return session;
    }

    private JSONObject rotate(String device, String oldRefresh) throws Exception {
        var next = api().expect("POST", REFRESH, null, json("refreshToken", oldRefresh), 200, null);
        require(device.equals(field(next, "deviceId")) && !oldRefresh.equals(field(next, "refreshToken")),
                "Refresh did not rotate for the same device");
        saveAuthenticated(next);
        return next;
    }

    private void checkRevoked(JSONObject session) throws Exception {
        api().expect("GET", PROFILE, field(session, "accessToken"), null, 401, null);
        api().expect("POST", REFRESH, null, json("refreshToken", field(session, "refreshToken")), 401, "SESSION_REVOKED");
    }

    private void saveAuthenticated(JSONObject session) throws Exception {
        require("AUTHENTICATED".equals(session.getString("status")) && session.getInt("expiresInSeconds") == 1_200,
                "Expected a 20-minute full session");
        vault.saveSession(json("deviceId", field(session, "deviceId")).put("accessToken", field(session, "accessToken"))
                .put("refreshToken", field(session, "refreshToken")));
    }

    private AcceptanceApi api() throws Exception {
        if (api == null) {
            String certificate = vault.preferences.getString("certificate", null);
            require(certificate != null, "Select the isolated API certificate first");
            api = new AcceptanceApi(DeviceVault.decode(certificate));
        }
        return api;
    }

    private void advance(Stage stage) throws Exception {
        DeviceVault.commit(vault.preferences.edit().putString("stage", stage.name()));
    }

    private static String handle(JSONObject response, String prefix) throws Exception {
        String value = field(response, "challengeId");
        require(value.matches(prefix + "[0-9]{1,20}"), "Unexpected device challenge handle");
        return value;
    }

    private static String field(JSONObject response, String name) throws Exception {
        String value = response.getString(name);
        require(!value.isBlank(), "Required response field is empty");
        return value;
    }

    private static JSONObject json(String key, Object value) throws Exception {
        return new JSONObject().put(key, value);
    }
}
