package io.cryptoatlas.server;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Set;

/** @param home where the database lives when no other one is given */
@ConfigurationProperties("atlas")
record Settings(Path home, Worker worker, @DefaultValue Team team, @DefaultValue Ai ai) {

    /**
     * @param hosts names besides this computer's own under which a team reaches the server, such as {@code atlas.example.com}
     * @param reset removes every account at the start, for a team whose only administrator has lost the password
     */
    record Team(@DefaultValue Set<String> hosts, @DefaultValue("false") boolean reset) {
    }

    /**
     * A language model that explains findings and drafts changes. Off unless somebody chooses one.
     *
     * @param model the model's name; left out, the newest Opus for Claude
     * @param url   where the model is reached; left out, the Claude API, or Ollama on this computer
     */
    record Ai(@DefaultValue("off") Provider provider, String model, URI url) {

        enum Provider {
            OFF,
            /** The Claude API. The key comes from the environment and is never stored. */
            CLAUDE,
            /** A model on this computer or in this network, behind the OpenAI chat interface that Ollama and others offer. */
            LOCAL
        }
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
