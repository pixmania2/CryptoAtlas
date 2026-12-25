package io.cryptoatlas.server;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.event.EventListener;
import org.springframework.core.env.Environment;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.net.InetAddress;
import java.util.stream.Stream;

@SpringBootApplication
@EnableConfigurationProperties(Settings.class)
@EnableScheduling
public class AtlasServer {

    private static final Logger LOG = LoggerFactory.getLogger(AtlasServer.class);

    private final Environment environment;

    AtlasServer(Environment environment) {
        this.environment = environment;
        InetAddress address = environment.getProperty("server.address", InetAddress.class);
        boolean encrypted = Stream.of("key-store", "certificate", "bundle").anyMatch(k -> environment.containsProperty("server.ssl." + k));
        if ((address == null || !address.isLoopbackAddress()) && !encrypted) {
            throw new CannotStart("Other computers could reach Crypto Atlas, and passwords would cross the network unencrypted.",
                    "Leave server.address at 127.0.0.1 and put a web server with TLS in front, or set server.ssl.certificate and "
                            + "server.ssl.certificate-private-key. docs/server.md shows both.");
        }
    }

    public static void main(String[] args) {
        SpringApplication.run(AtlasServer.class, args);
    }

    @EventListener(ApplicationReadyEvent.class)
    void ready() {
        LOG.info("Crypto Atlas is ready at http://localhost:{}", environment.getProperty("local.server.port"));
    }
}
