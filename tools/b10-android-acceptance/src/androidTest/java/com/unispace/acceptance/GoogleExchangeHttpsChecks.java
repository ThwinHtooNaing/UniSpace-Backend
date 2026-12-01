package com.unispace.acceptance;

import java.io.IOException;
import java.util.List;
import javax.net.ssl.SSLException;

final class GoogleExchangeHttpsChecks {
    private static final String CLIENT_ID = "offline.apps.googleusercontent.com";
    private final DeviceVault vault;
    private final byte[] certificate;
    private final byte[] unrelatedCertificate;

    GoogleExchangeHttpsChecks(DeviceVault vault, byte[] certificate, byte[] unrelatedCertificate) {
        this.vault = vault;
        this.certificate = certificate;
        this.unrelatedCertificate = unrelatedCertificate;
    }

    String run() throws Exception {
        var prefs = vault.preferences;
        check(prefs.getAll().isEmpty(), "Use a clean disposable app installation");
        try {
            var normal = prepare(certificate);
            var request = normal.beginGoogle(CLIENT_ID);
            normal.finishGoogle(request, "fixture-normal");
            check(normal.stage() == AcceptanceJourney.Stage.PROFILE, "The valid three-exchange sequence did not reach PROFILE");

            for (String variant : List.of("rejection", "malformed")) {
                var rejected = prepare(certificate);
                var challenge = rejected.beginGoogle(CLIENT_ID);
                try {
                    rejected.finishGoogle(challenge, "fixture-" + variant);
                    throw new AssertionError("Unexpected 401 incorrectly advanced to onboarding");
                } catch (AcceptanceApi.CheckFailed expected) {
                    String suffix = variant.equals("rejection") ? "HTTP 401 AUTH_PROVIDER_INVALID" : "HTTP 401";
                    check(expected.getMessage().endsWith(suffix), "HTTP rejection lost the status or problem code");
                    check(rejected.stage() == AcceptanceJourney.Stage.STOPPED, "HTTP rejection failed to stop the journey");
                }
            }

            for (String variant : List.of("disconnect", "truncated")) {
                var transport = prepare(certificate);
                var challenge = transport.beginGoogle(CLIENT_ID);
                try {
                    transport.finishGoogle(challenge, "fixture-" + variant);
                    throw new AssertionError("Transport fault incorrectly advanced to onboarding");
                } catch (AcceptanceApi.CheckFailed mislabeled) {
                    throw new AssertionError("The " + variant + " response was misclassified as an HTTP rejection");
                } catch (IOException expected) {
                    check(transport.stage() == AcceptanceJourney.Stage.STOPPED, "Transport failure did not stop the journey");
                }
            }

            try {
                prepare(unrelatedCertificate).beginGoogle(CLIENT_ID);
                throw new AssertionError("Untrusted HTTPS certificate was accepted");
            } catch (SSLException expected) {
                // TLS fails before challenge issuance.
            }
            return "PASS: three exchanges returned 401, 200, 401 and reached restricted onboarding\n"
                    + "PASS: unexpected and malformed 401 responses stopped with HTTP rejection\n"
                    + "PASS: disconnect and truncated response remained transport failures\n"
                    + "PASS: wrong certificate failed TLS before challenge issuance\n";
        } finally {
            DeviceVault.commit(prefs.edit().clear());
        }
    }

    private AcceptanceJourney prepare(byte[] anchor) throws Exception {
        DeviceVault.commit(vault.preferences.edit().remove("stage"));
        var journey = new AcceptanceJourney(vault);
        journey.setCertificate(anchor);
        return journey;
    }

    private static void check(boolean valid, String message) {
        if (!valid) throw new AssertionError(message);
    }
}
