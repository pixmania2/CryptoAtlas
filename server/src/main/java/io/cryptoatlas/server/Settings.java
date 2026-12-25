package io.cryptoatlas.server;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.nio.file.Path;
import java.time.Duration;
import java.util.Set;

/** @param home where the database lives when no other one is given */
@ConfigurationProperties("atlas")
record Settings(Path home, Worker worker, @DefaultValue Team team) {

    /**
     * @param hosts names besides this computer's own under which a team reaches the server, such as {@code atlas.example.com}
     */
    record Team(@DefaultValue Set<String> hosts) {
    }

    /**
     * @param count how many worker programs to start; 0 when they are started by hand
     * @param jar   the worker program
     * @param token what a worker shows to be let in; made up on each start when left out
     * @param lease how long a worker may be silent before its scan is given to another one
     */
    record Worker(int count, String jar, String token, Duration lease) {
    }
}
