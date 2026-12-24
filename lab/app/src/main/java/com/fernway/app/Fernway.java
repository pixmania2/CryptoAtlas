package com.fernway.app;

import java.time.Duration;
import java.time.Instant;

/**
 * Runs part of Fernway so that there is something to record and to probe. It serves HTTPS on a port of this computer
 * and repeats the same small round of work until its time is up.
 */
public final class Fernway {

    private Fernway() {
    }

    public static void main(String[] args) throws Exception {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : 8443;
        Instant end = Instant.now().plus(Duration.ofSeconds(args.length > 1 ? Long.parseLong(args[1]) : 300));

        HttpsEndpoint endpoint = new HttpsEndpoint(port);
        System.out.println("Fernway is listening on https://localhost:" + endpoint.port());
        Shift shift = new Shift();
        while (Instant.now().isBefore(end)) {
            shift.work();
            endpoint.checkHealth();
            Thread.sleep(500);
        }
        endpoint.close();
    }
}
