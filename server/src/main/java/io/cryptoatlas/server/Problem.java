package io.cryptoatlas.server;

import org.springframework.http.HttpStatus;
import org.springframework.web.ErrorResponseException;
import org.springframework.http.ProblemDetail;

/** Something the person can act on. The text is shown to them as it is. */
class Problem extends ErrorResponseException {

    private Problem(HttpStatus status, String text) {
        super(status, ProblemDetail.forStatusAndDetail(status, text), null);
    }

    static Problem missing(String what) {
        return new Problem(HttpStatus.NOT_FOUND, "There is no such " + what + ".");
    }

    static Problem invalid(String text) {
        return new Problem(HttpStatus.BAD_REQUEST, text);
    }

    static Problem unauthorized(String text) {
        return new Problem(HttpStatus.UNAUTHORIZED, text);
    }

    static Problem slowDown(String text) {
        return new Problem(HttpStatus.TOO_MANY_REQUESTS, text);
    }

    /** Another program that the server asked did not give a usable answer. */
    static Problem unanswered(String text) {
        return new Problem(HttpStatus.BAD_GATEWAY, text);
    }

    static Problem conflict(String text) {
        return new Problem(HttpStatus.CONFLICT, text);
    }
}
