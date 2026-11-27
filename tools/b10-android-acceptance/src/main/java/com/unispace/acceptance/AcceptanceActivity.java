package com.unispace.acceptance;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.text.InputType;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.credentials.CredentialManager;
import androidx.credentials.GetCredentialRequest;
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import javax.net.ssl.SSLException;

public final class AcceptanceActivity extends Activity {
    private static final int SELECT_CERTIFICATE = 10;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final CancellationSignal cancellation = new CancellationSignal();
    private final SharedPreferences.OnSharedPreferenceChangeListener googleListener = (preferences, key) -> {
        if (GoogleAttempt.STATUS_KEY.equals(key)) showGoogleStatus();
    };
    private DeviceVault vault;
    private AcceptanceJourney journey;
    private GoogleAttempt googleAttempt;
    private LinearLayout panel;
    private TextView status, httpsStatus, googleStatus;
    private EditText audience, first, last, student, email, otp;
    private Button certificate, check, google, send, verify, enroll, restore, rotate, signOut;
    private boolean busy;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        vault = new DeviceVault(this);
        journey = new AcceptanceJourney(vault);

        var scroll = new ScrollView(this);
        scroll.setFitsSystemWindows(true);
        panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        int padding = Math.round(20 * getResources().getDisplayMetrics().density);
        panel.setPadding(padding, padding, padding, padding);
        scroll.addView(panel);
        setContentView(scroll);

        var title = new TextView(this);
        title.setTextSize(24);
        title.setText("UniSpace B10 Acceptance");
        panel.addView(title);
        status = new TextView(this);
        status.setTextIsSelectable(true);
        panel.addView(status);
        httpsStatus = new TextView(this);
        httpsStatus.setId(R.id.https_status);
        httpsStatus.setText("HTTPS has not been checked");
        httpsStatus.setTextIsSelectable(true);
        panel.addView(httpsStatus);
        googleStatus = new TextView(this);
        googleStatus.setId(R.id.google_status);
        googleStatus.setTextIsSelectable(true);
        googleStatus.setSaveEnabled(false);
        panel.addView(googleStatus);
        vault.preferences.registerOnSharedPreferenceChangeListener(googleListener);
        showGoogleStatus();

        certificate = button("Select isolated API certificate", this::selectCertificate);
        check = button("Verify HTTPS at 10.0.2.2:18443", () -> runHttpsCheck(journey::checkHttps));
        check.setId(R.id.verify_https);
        audience = field("Web OAuth client ID", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        audience.setText(vault.preferences.getString("audience", ""));
        google = button("Request Google ID token", () -> confirm("Start approved Google sign-in?", "Use the approved Google account.", this::google));
        first = field("Synthetic first name", InputType.TYPE_CLASS_TEXT);
        last = field("Synthetic last name", InputType.TYPE_CLASS_TEXT);
        student = field("Synthetic Student ID", InputType.TYPE_CLASS_TEXT);
        email = field("Approved university inbox", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        send = button("Save profile and send one OTP", () -> confirm("Send the approved registration email?",
                "This consumes the single Gmail send attempt.", this::send));
        otp = field("Six-digit code", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        verify = button("Verify registration OTP", () -> {
            String code = value(otp);
            otp.setText("");
            run(() -> journey.verifyOtp(code));
        });
        enroll = button("Enroll this test device", () -> confirm("Is SMTP disabled on the isolated API?",
                "Continue after the isolated API restarts with the same keys and database and its SMTP host unset.",
                () -> run(journey::enroll)));
        restore = button("Restore after API and app restart", () -> run(journey::restore));
        rotate = button("Verify rotation and refresh replay rejection", () -> run(journey::rotateAndCheckRevocation));
        signOut = button("Sign out and verify revocation", () -> run(journey::signOut));

        show("Current step: " + journey.stage());
    }

    private void selectCertificate() {
        var pick = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        pick.addCategory(Intent.CATEGORY_OPENABLE);
        pick.setType("*/*");
        startActivityForResult(pick, SELECT_CERTIFICATE);
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == SELECT_CERTIFICATE && result == RESULT_OK && data != null && data.getData() != null) {
            run(() -> {
                try (var input = getContentResolver().openInputStream(data.getData())) {
                    journey.setCertificate(AcceptanceApi.read(input, 16_384));
                }
                return "Isolated API certificate selected";
            });
        }
    }

    private void google() {
        if (busy) return;
        String client = value(audience);
        var attempt = startGoogleAttempt();
        executor.execute(() -> {
            try {
                var proof = journey.beginGoogle(client);
                if (attempt.challengesReady()) runOnUiThread(() -> requestGoogle(attempt, client, proof));
            } catch (Exception failure) {
                attempt.preparationFailed(failure);
            }
        });
    }

    GoogleAttempt startGoogleAttempt() {
        busy = true;
        updateControls();
        googleAttempt = new GoogleAttempt(vault.preferences, executor, () -> runOnUiThread(() -> {
            if (isDestroyed()) return;
            status.setText("Current step: " + journey.stage());
            finishOperation();
        }));
        return googleAttempt;
    }

    private void requestGoogle(GoogleAttempt attempt, String client, AcceptanceJourney.GoogleRequest proof) {
        if (isDestroyed()) return;
        try {
            var option = new GetSignInWithGoogleOption.Builder(client).setNonce(proof.nonce).build();
            var request = new GetCredentialRequest.Builder().addCredentialOption(option).build();
            var manager = CredentialManager.create(this);
            if (attempt.requestDispatched()) {
                manager.getCredentialAsync(this, request, cancellation, getMainExecutor(),
                        attempt.callback(proof.returning, token -> journey.finishGoogle(proof, token)));
            }
        } catch (Exception failure) {
            attempt.providerLaunchFailed();
        }
    }

    private void send() {
        String firstName = value(first);
        String lastName = value(last);
        String studentId = value(student);
        String inbox = value(email);
        run(() -> journey.issueOtp(firstName, lastName, studentId, inbox));
    }

    private void confirm(String title, String message, Runnable next) {
        new AlertDialog.Builder(this).setTitle(title).setMessage(message)
                .setNegativeButton("Cancel", null).setPositiveButton("Confirm", (dialog, which) -> next.run()).show();
    }

    private Button button(String label, Runnable action) {
        var button = new Button(this);
        button.setText(label);
        button.setOnClickListener(view -> action.run());
        panel.addView(button);
        return button;
    }

    private EditText field(String hint, int input) {
        var field = new EditText(this);
        field.setHint(hint);
        field.setSingleLine(true);
        field.setInputType(input);
        field.setSaveEnabled(false);
        field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        panel.addView(field);
        return field;
    }

    private static String value(EditText input) { return input.getText().toString().trim(); }

    private void run(Action action) {
        run(status, action);
    }

    void runHttpsCheck(Action action) {
        run(httpsStatus, action);
    }

    private void run(TextView result, Action action) {
        busy = true;
        result.setText("Checking…");
        updateControls();
        executor.execute(() -> {
            String message = perform(action);
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                result.setText(message);
                finishOperation();
            });
        });
    }

    private static String perform(Action action) {
        try {
            return action.perform();
        } catch (Exception failure) {
            if (failure instanceof AcceptanceApi.CheckFailed) return failure.getMessage();
            if (failure instanceof SSLException) return "HTTPS validation failed";
            return "Acceptance step failed: " + failure.getClass().getSimpleName();
        }
    }

    private void finishOperation() {
        if (isDestroyed()) return;
        busy = false;
        updateControls();
    }

    private void show(String message) {
        status.setText(message);
        updateControls();
    }

    private void showGoogleStatus() {
        googleStatus.setText(GoogleAttempt.lastStatus(vault.preferences).message);
    }

    private void updateControls() {
        var stage = journey.stage();
        certificate.setVisibility(stage == AcceptanceJourney.Stage.SETUP ? View.VISIBLE : View.GONE);
        certificate.setEnabled(!busy);
        check.setEnabled(!busy);
        boolean googleStep = stage == AcceptanceJourney.Stage.SETUP || stage == AcceptanceJourney.Stage.TRUSTED_RETURN;
        visible(audience, googleStep);
        audience.setEnabled(!busy && stage == AcceptanceJourney.Stage.SETUP);
        visible(google, googleStep);
        google.setEnabled(!busy);
        step(AcceptanceJourney.Stage.PROFILE, first, last, student, email, send);
        step(AcceptanceJourney.Stage.OTP, otp, verify);
        step(AcceptanceJourney.Stage.ENROLLMENT, enroll);
        step(AcceptanceJourney.Stage.RESTART, restore);
        step(AcceptanceJourney.Stage.ROTATE, rotate);
        step(AcceptanceJourney.Stage.SIGN_OUT, signOut);
    }

    private void step(AcceptanceJourney.Stage expected, View... views) {
        boolean show = !busy && journey.stage() == expected;
        for (var view : views) visible(view, show);
    }

    private static void visible(View view, boolean shown) { view.setVisibility(shown ? View.VISIBLE : View.GONE); }

    @Override protected void onDestroy() {
        vault.preferences.unregisterOnSharedPreferenceChangeListener(googleListener);
        if (googleAttempt != null) googleAttempt.activityDestroyed();
        cancellation.cancel();
        executor.shutdown();
        super.onDestroy();
    }

    @FunctionalInterface interface Action { String perform() throws Exception; }
}
