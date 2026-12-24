package io.cryptoatlas.server;

import org.springframework.boot.diagnostics.AbstractFailureAnalyzer;
import org.springframework.boot.diagnostics.FailureAnalysis;

/** A reason not to start that the person at the computer can do something about. It is shown without a stack trace. */
class CannotStart extends RuntimeException {

    private final String advice;

    CannotStart(String reason, String advice) {
        super(reason);
        this.advice = advice;
    }

    static class Explanation extends AbstractFailureAnalyzer<CannotStart> {
        @Override
        protected FailureAnalysis analyze(Throwable root, CannotStart cause) {
            return new FailureAnalysis(cause.getMessage(), cause.advice, cause);
        }
    }
}
