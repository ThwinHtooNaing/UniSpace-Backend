package com.unispace.acceptance;

import android.app.Activity;
import android.app.Instrumentation;
import android.os.Bundle;
import javax.net.ssl.SSLHandshakeException;
import javax.net.ssl.SSLPeerUnverifiedException;

public final class HttpsSmokeInstrumentation extends Instrumentation {
    private Bundle arguments;

    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        arguments = args;
        start();
    }

    @Override public void onStart() {
        if ("google-diagnostics".equals(arguments.getString("mode"))) {
            runGoogleDiagnostics();
            return;
        }
        if ("session-keystore".equals(arguments.getString("mode"))) {
            runSessionKeystore();
            return;
        }
        if ("google-exchange-https".equals(arguments.getString("mode"))) {
            runGoogleExchangeHttps();
            return;
        }
        var result = new Bundle();
        int status = Activity.RESULT_CANCELED;
        try {
            var vault = new DeviceVault(getTargetContext());
            String previousCertificate = vault.preferences.getString("certificate", null);
            try {
                var journey = new AcceptanceJourney(vault);
                if ("wrong-hostname".equals(arguments.getString("mode"))) {
                    journey.setCertificate(certificate("certificate"));
                    expectHostnameRejection(journey);
                    result.putString("stream", "\nPASS: trusted certificate for a different hostname rejected\n");
                } else {
                    journey.setCertificate(certificate("unrelatedCertificate"));
                    expectTrustRejection(journey);
                    journey.setCertificate(certificate("certificate"));
                    journey.checkHttps();
                    result.putString("stream", "\nPASS: unrelated certificate rejected\n"
                            + "PASS: APK received HTTP 401 AUTHENTICATION_REQUIRED for anonymous HTTPS /api/v1/me/profile\n");
                }
            } finally {
                DeviceVault.commit(vault.preferences.edit().putString("certificate", previousCertificate));
            }
            status = Activity.RESULT_OK;
        } catch (Exception failure) {
            result.putString("stream", "\nFAIL: " + failure.getClass().getSimpleName() + "\n");
        }
        finish(status, result);
    }

    private void runSessionKeystore() {
        var result = new Bundle();
        try {
            result.putString("stream", "\n" + new SessionKeystoreChecks(getTargetContext()).run());
            finish(Activity.RESULT_OK, result);
        } catch (Exception | AssertionError failure) {
            result.putString("stream", "\nFAIL: " + failure.getClass().getSimpleName() + "\n");
            finish(Activity.RESULT_CANCELED, result);
        }
    }

    private void runGoogleExchangeHttps() {
        var result = new Bundle();
        try {
            String report = new GoogleExchangeHttpsChecks(new DeviceVault(getTargetContext()),
                    certificate("certificate"), certificate("unrelatedCertificate")).run();
            result.putString("stream", "\n" + report);
            finish(Activity.RESULT_OK, result);
        } catch (AssertionError failure) {
            result.putString("stream", "\nFAIL: " + failure.getMessage() + "\n");
            finish(Activity.RESULT_CANCELED, result);
        } catch (Exception failure) {
            result.putString("stream", "\nFAIL: " + failure.getClass().getSimpleName() + "\n");
            finish(Activity.RESULT_CANCELED, result);
        }
    }

    private void runGoogleDiagnostics() {
        var result = new Bundle();
        try {
            result.putString("stream", "\n" + new GoogleDiagnosticsChecks(this).run());
            finish(Activity.RESULT_OK, result);
        } catch (AssertionError failure) {
            result.putString("stream", "\nFAIL: " + failure.getMessage() + "\n");
            finish(Activity.RESULT_CANCELED, result);
        } catch (Exception failure) {
            var trace = new StringBuilder("\nFAIL: ").append(failure.getClass().getSimpleName()).append('\n');
            for (StackTraceElement frame : failure.getStackTrace()) {
                if (frame.getClassName().startsWith("com.unispace.acceptance.")) trace.append("  at ").append(frame).append('\n');
            }
            result.putString("stream", trace.toString());
            finish(Activity.RESULT_CANCELED, result);
        }
    }

    private byte[] certificate(String name) {
        return DeviceVault.decode(arguments.getString(name));
    }

    private static void expectTrustRejection(AcceptanceJourney journey) throws Exception {
        try {
            journey.checkHttps();
        } catch (SSLHandshakeException expected) {
            return;
        }
        throw new IllegalStateException("HTTPS accepted an unrelated certificate");
    }

    private static void expectHostnameRejection(AcceptanceJourney journey) throws Exception {
        try {
            journey.checkHttps();
        } catch (SSLPeerUnverifiedException expected) {
            return;
        }
        throw new IllegalStateException("HTTPS accepted a mismatched hostname");
    }
}
