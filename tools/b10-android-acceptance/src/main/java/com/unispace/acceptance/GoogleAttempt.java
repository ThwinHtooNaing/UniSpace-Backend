package com.unispace.acceptance;

import android.content.SharedPreferences;
import android.util.Log;
import androidx.credentials.CredentialManagerCallback;
import androidx.credentials.CustomCredential;
import androidx.credentials.GetCredentialResponse;
import androidx.credentials.exceptions.GetCredentialCancellationException;
import androidx.credentials.exceptions.GetCredentialException;
import androidx.credentials.exceptions.GetCredentialInterruptedException;
import androidx.credentials.exceptions.GetCredentialProviderConfigurationException;
import androidx.credentials.exceptions.NoCredentialException;
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential;
import java.io.IOException;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import javax.net.ssl.SSLException;

final class GoogleAttempt {
    static final String STATUS_KEY = "googleAttemptStatus";
    private static final String TAG = "B10GoogleAttempt";

    enum Status {
        NOT_STARTED("Google sign-in has not started"),
        PREPARING("Checking HTTPS and preparing Google challenges"),
        CHALLENGES_READY("Google challenges ready"),
        REQUEST_DISPATCHED("Credential Manager request dispatched · waiting for Google"),
        CALLBACK_RECEIVED("Credential Manager returned a response"),
        TOKEN_PARSED("Google ID token parsed"),
        EXCHANGE_STARTED("Submitting Google proof to the isolated API"),
        ONBOARDING_PASSED("Google exchange and onboarding passed · nonce mismatch and challenge replay denied"),
        TRUSTED_RETURN_PASSED("Returning Google sign-in and trusted-key proof passed"),
        CANCELED("Credential Manager canceled Google sign-in"),
        INTERRUPTED("Google sign-in was interrupted before exchange"),
        NO_CREDENTIAL("Credential Manager found no eligible Google credential"),
        PROVIDER_CONFIGURATION_ERROR("Credential Manager provider configuration error"),
        PROVIDER_ERROR("Credential Manager provider error"),
        UNEXPECTED_CREDENTIAL("Credential Manager returned an unexpected credential"),
        PARSING_FAILED("Google ID-token parsing failed"),
        TLS_FAILED("HTTPS validation failed during Google sign-in"),
        TRANSPORT_FAILED("Transport failed during Google sign-in"),
        PREPARATION_FAILED("Google sign-in preparation failed"),
        EXCHANGE_REJECTED("Isolated API returned an unexpected Google exchange result"),
        EXCHANGE_FAILED("Google exchange could not complete");

        final String message;

        Status(String message) { this.message = message; }
    }

    private final SharedPreferences preferences;
    private final Executor executor;
    private final Runnable onFinished;
    private Status status;

    GoogleAttempt(SharedPreferences preferences, Executor executor, Runnable onFinished) {
        this.preferences = preferences;
        this.executor = executor;
        this.onFinished = onFinished;
        record(Status.PREPARING);
    }

    static Status lastStatus(SharedPreferences preferences) {
        try {
            return Status.valueOf(preferences.getString(STATUS_KEY, Status.NOT_STARTED.name()));
        } catch (IllegalArgumentException invalid) {
            return Status.NOT_STARTED;
        }
    }

    boolean challengesReady() { return move(Status.PREPARING, Status.CHALLENGES_READY); }

    boolean requestDispatched() { return move(Status.CHALLENGES_READY, Status.REQUEST_DISPATCHED); }

    void preparationFailed(Exception error) {
        finish(Status.PREPARING, transportStatus(error, Status.PREPARATION_FAILED));
    }

    void providerLaunchFailed() {
        finish(Status.CHALLENGES_READY, Status.PROVIDER_ERROR);
        finish(Status.REQUEST_DISPATCHED, Status.PROVIDER_ERROR);
    }

    synchronized void activityDestroyed() {
        switch (status) {
            case PREPARING, CHALLENGES_READY, REQUEST_DISPATCHED, CALLBACK_RECEIVED, TOKEN_PARSED -> record(Status.INTERRUPTED);
            default -> { }
        }
    }

    CredentialManagerCallback<GetCredentialResponse, GetCredentialException> callback(boolean returning, Exchange exchange) {
        return new CredentialManagerCallback<>() {
            @Override public void onResult(GetCredentialResponse response) {
                if (!move(Status.REQUEST_DISPATCHED, Status.CALLBACK_RECEIVED)) return;
                if (!(response.getCredential() instanceof CustomCredential credential)
                        || !GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL.equals(credential.getType())) {
                    finish(Status.CALLBACK_RECEIVED, Status.UNEXPECTED_CREDENTIAL);
                    return;
                }
                String token;
                try {
                    token = GoogleIdTokenCredential.createFrom(credential.getData()).getIdToken();
                    if (token.isBlank()) {
                        finish(Status.CALLBACK_RECEIVED, Status.PARSING_FAILED);
                        return;
                    }
                } catch (Exception invalid) {
                    finish(Status.CALLBACK_RECEIVED, Status.PARSING_FAILED);
                    return;
                }
                if (!move(Status.CALLBACK_RECEIVED, Status.TOKEN_PARSED)) return;
                try {
                    executor.execute(() -> submit(exchange, returning, token));
                } catch (RejectedExecutionException destroyed) {
                    finish(Status.TOKEN_PARSED, Status.INTERRUPTED);
                }
            }

            @Override public void onError(GetCredentialException failure) {
                finish(Status.REQUEST_DISPATCHED, providerStatus(failure));
            }
        };
    }

    private void submit(Exchange exchange, boolean returning, String token) {
        if (!move(Status.TOKEN_PARSED, Status.EXCHANGE_STARTED)) return;
        try {
            exchange.submit(token);
            finish(Status.EXCHANGE_STARTED, returning ? Status.TRUSTED_RETURN_PASSED : Status.ONBOARDING_PASSED);
        } catch (AcceptanceApi.CheckFailed rejected) {
            finish(Status.EXCHANGE_STARTED, Status.EXCHANGE_REJECTED);
        } catch (Exception failure) {
            finish(Status.EXCHANGE_STARTED, transportStatus(failure, Status.EXCHANGE_FAILED));
        }
    }

    private static Status transportStatus(Exception failure, Status otherwise) {
        if (failure instanceof SSLException) return Status.TLS_FAILED;
        if (failure instanceof IOException && !(failure instanceof AcceptanceApi.CheckFailed)) return Status.TRANSPORT_FAILED;
        return otherwise;
    }

    private static Status providerStatus(GetCredentialException failure) {
        if (failure instanceof GetCredentialCancellationException) return Status.CANCELED;
        if (failure instanceof GetCredentialInterruptedException) return Status.INTERRUPTED;
        if (failure instanceof NoCredentialException) return Status.NO_CREDENTIAL;
        if (failure instanceof GetCredentialProviderConfigurationException) return Status.PROVIDER_CONFIGURATION_ERROR;
        return Status.PROVIDER_ERROR;
    }

    private void finish(Status expected, Status next) {
        if (move(expected, next)) onFinished.run();
    }

    private synchronized boolean move(Status expected, Status next) {
        if (status != expected) return false;
        record(next);
        return true;
    }

    private void record(Status event) {
        status = event;
        preferences.edit().putString(STATUS_KEY, event.name()).apply();
        Log.i(TAG, event.name());
    }

    @FunctionalInterface interface Exchange { void submit(String token) throws Exception; }
}
