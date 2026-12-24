package org.larkfield;

import java.security.GeneralSecurityException;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;

public class Handshake {

    sealed interface Mode permits Strict, Relaxed { }
    record Strict() implements Mode { }
    record Relaxed(String protocol) implements Mode { }

    SSLContext context(Mode mode) throws GeneralSecurityException {
        String protocol = switch (mode) {
            case Strict s -> "TLSv1.3";
            case Relaxed r -> r.protocol();
        };
        return SSLContext.getInstance(protocol); // AK607
    }

    SSLContext legacyPartner() throws GeneralSecurityException {
        return context(new Relaxed("TLSv1"));
    }

    void engine(SSLEngine engine) {
        List<String> suites = new ArrayList<>();
        suites.add("TLS_ECDHE_RSA_WITH_AES_256_GCM_SHA384");
        suites.add("TLS_DHE_RSA_WITH_3DES_EDE_CBC_SHA");
        engine.setEnabledCipherSuites(suites.toArray(new String[0])); // AK608
        engine.setEnabledProtocols(Stream.of("1.2", "1.3").map(v -> "TLSv" + v).toArray(String[]::new)); // AK609
    }

    private KeyPairGenerator generator;

    void prepare() throws GeneralSecurityException {
        generator = KeyPairGenerator.getInstance("DSA"); // AK610
    }

    void size() {
        generator.initialize(1024);
    }

    static String name(String hash, String key) {
        return hash.replace("-", "") + "with" + key;
    }

    List<Signature> all() {
        return Stream.of("SHA-256", "SHA-1").map(h -> name(h, "ECDSA")).map(n -> {
            try {
                return Signature.getInstance(n); // AK611
            } catch (GeneralSecurityException e) {
                throw new IllegalStateException(e);
            }
        }).collect(Collectors.toList());
    }
}
