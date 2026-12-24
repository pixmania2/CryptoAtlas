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

@SpringBootApplication
@EnableConfigurationProperties(Settings.class)
@EnableScheduling
public class AtlasServer {

    private static final Logger LOG = LoggerFactory.getLogger(AtlasServer.class);

    private final Environment environment;

    AtlasServer(Environment environment) {
        this.environment = environment;
    }

    public static void main(String[] args) {
        SpringApplication.run(AtlasServer.class, args);
    }

    @EventListener(ApplicationReadyEvent.class)
    void ready() {
        LOG.info("Crypto Atlas is ready at http://localhost:{}", environment.getProperty("local.server.port"));
    }
}
