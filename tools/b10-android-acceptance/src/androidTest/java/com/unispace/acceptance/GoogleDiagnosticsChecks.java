package com.unispace.acceptance;

import static com.unispace.acceptance.GoogleAttempt.Status.*;

import android.app.Instrumentation;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.widget.TextView;
import androidx.credentials.CustomCredential;
import androidx.credentials.GetCredentialResponse;
import androidx.credentials.exceptions.GetCredentialCancellationException;
import androidx.credentials.exceptions.GetCredentialProviderConfigurationException;
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

final class GoogleDiagnosticsChecks {
    private static final String FIXTURE_TOKEN = encode("{\"alg\":\"RS256\"}") + "."
            + encode("{\"sub\":\"offline-fixture-subject\"}") + "." + encode("invalid fixture signature");
    private static final String HTTPS_OK = "Trusted HTTPS · anonymous profile denied (401)";
    private final Instrumentation instrumentation;
    private AcceptanceActivity activity;

    GoogleDiagnosticsChecks(Instrumentation instrumentation) {
        this.instrumentation = instrumentation;
    }

    String run() throws Exception {
        var context = instrumentation.getTargetContext();
        var vault = new DeviceVault(context);
        var preferences = vault.preferences;
        check(!preferences.contains("certificate") && new AcceptanceJourney(vault).stage() == AcceptanceJourney.Stage.SETUP,
                "Use an offline test installation with no configured certificate");
        String priorStatus = preferences.getString(GoogleAttempt.STATUS_KEY, null);
        String priorStage = preferences.getString("stage", null);
        var report = new StringBuilder();
        activity = (AcceptanceActivity) instrumentation.startActivitySync(
                new Intent(context, AcceptanceActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        try {
            var submissions = new AtomicInteger();
            var response = validResponse();
            var successful = startDispatched().callback(false, token -> {
                check(FIXTURE_TOKEN.equals(token), "The stub exchange received the wrong fixture");
                submissions.incrementAndGet();
            });
            instrumentation.runOnMainSync(() -> {
                successful.onResult(response);
                successful.onResult(response);
            });
            awaitText(R.id.google_status, ONBOARDING_PASSED.message);
            check(submissions.get() == 1, "The valid callback did not submit exactly once");
            pass(report, "Successful callback parsed and submitted once to the stub");

            instrumentation.runOnMainSync(() -> activity.runHttpsCheck(() -> HTTPS_OK));
            awaitText(R.id.https_status, HTTPS_OK);
            awaitText(R.id.google_status, ONBOARDING_PASSED.message);
            instrumentation.runOnMainSync(() -> activity.findViewById(R.id.verify_https).performClick());
            awaitText(R.id.https_status, "Select the isolated API certificate first");
            awaitText(R.id.google_status, ONBOARDING_PASSED.message);
            pass(report, "Successful and failed HTTPS checks leave the Google outcome visible");

            recreate();
            awaitText(R.id.google_status, ONBOARDING_PASSED.message);
            pass(report, "Completed Google outcome survives Activity recreation");

            var canceled = startDispatched().callback(false, token -> submissions.incrementAndGet());
            instrumentation.runOnMainSync(() -> canceled.onError(new GetCredentialCancellationException("offline only")));
            awaitText(R.id.google_status, CANCELED.message);
            check(submissions.get() == 1, "Cancellation submitted an exchange");
            pass(report, "Cancellation is reported without exchange");

            var provider = startDispatched().callback(false, token -> submissions.incrementAndGet());
            instrumentation.runOnMainSync(() -> provider.onError(new GetCredentialProviderConfigurationException("offline only")));
            awaitText(R.id.google_status, PROVIDER_CONFIGURATION_ERROR.message);
            check(submissions.get() == 1, "Provider failure submitted an exchange");
            pass(report, "Provider configuration failure has a distinct outcome");

            var invalid = startDispatched().callback(false, token -> submissions.incrementAndGet());
            var malformed = new GetCredentialResponse(new CustomCredential(
                    GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL, new Bundle()));
            instrumentation.runOnMainSync(() -> invalid.onResult(malformed));
            awaitText(R.id.google_status, PARSING_FAILED.message);
            check(submissions.get() == 1, "Malformed callback submitted an exchange");
            pass(report, "Token parsing failure cannot submit an exchange");

            var transport = startDispatched().callback(false, token -> { throw new SocketTimeoutException("offline only"); });
            instrumentation.runOnMainSync(() -> transport.onResult(response));
            awaitText(R.id.google_status, TRANSPORT_FAILED.message);
            pass(report, "Exchange transport failure has a distinct outcome");

            var pending = startDispatched().callback(false, token -> submissions.incrementAndGet());
            recreate();
            awaitText(R.id.google_status, INTERRUPTED.message);
            instrumentation.runOnMainSync(() -> pending.onResult(response));
            awaitText(R.id.google_status, INTERRUPTED.message);
            check(submissions.get() == 1, "Late callback from a destroyed Activity submitted an exchange");
            pass(report, "Pending callback is interrupted on recreation and a late result is ignored");

            DeviceVault.commit(preferences.edit().putString("stage", AcceptanceJourney.Stage.STOPPED.name()));
            try {
                new AcceptanceJourney(vault).beginGoogle("offline.apps.googleusercontent.com");
                throw new AssertionError("Stopped run accepted another Google attempt");
            } catch (AcceptanceApi.CheckFailed expected) {
                check("Google sign-in is unavailable at this step".equals(expected.getMessage()),
                        "Stopped run did not reject at the one-shot guard");
            }
            pass(report, "Existing stopped-run guard rejects another attempt before HTTPS or challenges");
            return report.toString();
        } finally {
            instrumentation.runOnMainSync(() -> activity.finish());
            instrumentation.waitForIdleSync();
            DeviceVault.commit(preferences.edit().putString(GoogleAttempt.STATUS_KEY, priorStatus).putString("stage", priorStage));
        }
    }

    private GoogleAttempt startDispatched() {
        var attempt = new AtomicReference<GoogleAttempt>();
        instrumentation.runOnMainSync(() -> attempt.set(activity.startGoogleAttempt()));
        check(attempt.get().challengesReady() && attempt.get().requestDispatched(), "Could not set up the simulated callback");
        return attempt.get();
    }

    private void recreate() {
        var monitor = instrumentation.addMonitor(AcceptanceActivity.class.getName(), null, false);
        var previous = activity;
        instrumentation.runOnMainSync(previous::recreate);
        var replacement = instrumentation.waitForMonitorWithTimeout(monitor, 8_000);
        check(replacement instanceof AcceptanceActivity && replacement != previous, "Activity recreation was not observed");
        activity = (AcceptanceActivity) replacement;
        instrumentation.waitForIdleSync();
    }

    private void awaitText(int id, String expected) {
        var actual = new AtomicReference<String>();
        long deadline = SystemClock.elapsedRealtime() + 8_000;
        do {
            instrumentation.runOnMainSync(() -> actual.set(((TextView) activity.findViewById(id)).getText().toString()));
            if (expected.equals(actual.get())) return;
            SystemClock.sleep(50);
        } while (SystemClock.elapsedRealtime() < deadline);
        throw new AssertionError("Expected status not displayed: " + expected);
    }

    private static GetCredentialResponse validResponse() {
        var fixture = new GoogleIdTokenCredential.Builder().setId("offline-fixture-user").setIdToken(FIXTURE_TOKEN).build();
        return new GetCredentialResponse(new CustomCredential(GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL, fixture.getData()));
    }

    private static String encode(String value) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    private static void pass(StringBuilder report, String description) { report.append("PASS: ").append(description).append('\n'); }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
