package com.unispace.notification.application;

public interface PushGateway {
    enum Outcome { ACCEPTED, INVALID_TOKEN, RETRY, FAILED }

    record Result(Outcome outcome, int retryAfterSeconds) {
        public Result(Outcome outcome) { this(outcome, 0); }
    }

    Result send(String token, String inboxReference);
}
