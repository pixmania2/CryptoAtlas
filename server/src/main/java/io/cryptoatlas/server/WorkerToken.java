package io.cryptoatlas.server;

import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.util.HexFormat;

/** The secret that workers show. */
@Component
class WorkerToken {

    private final String value;

    WorkerToken(Settings settings) {
        String given = settings.worker().token();
        if (given == null || given.isBlank()) {
            byte[] random = new byte[32];
            new SecureRandom().nextBytes(random);
            given = HexFormat.of().formatHex(random);
        }
        value = given;
    }

    String value() {
        return value;
    }
}
