package io.cryptoatlas.core.plan;

import io.cryptoatlas.core.algorithm.Algorithm;
import io.cryptoatlas.core.algorithm.QuantumStatus;
import io.cryptoatlas.core.map.MapBuilder;
import io.cryptoatlas.core.model.Finding;
import io.cryptoatlas.core.model.Location;

/**
 * The kinds of work that a migration is made of. The days are starting guesses for one experienced person, and a plan can
 * replace them step by step.
 */
public enum Change {
    PLATFORM("Make post-quantum algorithms available", 5, 0,
            "Java has ML-KEM and ML-DSA since version 24, and hybrid key exchange for TLS since version 27. OpenSSL has all three since 3.5."),
    TLS("Move connections to TLS 1.3 with X25519MLKEM768", 3, 0.25,
            "Keep X25519 as a second choice until every client can use the hybrid exchange."),
    SSH("Move SSH to mlkem768x25519-sha256", 1, 0.25,
            "OpenSSH has it since version 9.9."),
    KEY_EXCHANGE("Replace %s with ML-KEM-768", 5, 1,
            "Combine it with the old exchange at first. Data that is already stored needs to be encrypted again."),
    SIGNATURE("Replace %s with ML-DSA-65", 5, 1,
            "Whoever checks the signatures must accept the new ones before anything is signed with them. They are about 3,300 bytes long."),
    CERTIFICATE("Replace the certificate %s", 2, 0.5,
            "Needs an issuer that offers ML-DSA. Until then, a short lifetime limits what a forged one is worth. The old one works until its last day, unless everyone stops trusting it. "
                    + "For one that belongs to somebody else, such as a public authority, wait for its successor."),
    TRUST("Update the trusted certificates in %s", 1, 0,
            "Take the list again from whoever publishes it, once it has post-quantum authorities, and take out the ones that are no longer needed."),
    KEY("Replace the key in %s", 2, 0.5,
            "Everything that knows the old key must learn the new one."),
    HASH("Replace %s with SHA-256", 1, 0.5,
            "Values that are already stored, such as checksums, need to be worked out again. If a protocol demands the old one, move to a newer protocol."),
    PASSWORD("Replace %s with Argon2id or PBKDF2 with SHA-256", 3, 0.5,
            "Stored passwords can only be changed when their owner next logs in."),
    CIPHER("Replace %s with AES-256-GCM", 3, 1,
            "Data that is already stored needs to be encrypted again."),
    LIBRARY("Update or replace %s", 2, 0.25,
            "Look for a version that offers another algorithm, or for a setting that chooses one.");

    /** Work does not grow without end with the number of places. After this many, it is the same edit again. */
    private static final int MOST_PLACES = 20;

    private final String title;
    private final double base;
    private final double perPlace;
    private final String advice;

    Change(String title, double base, double perPlace, String advice) {
        this.title = title;
        this.base = base;
        this.perPlace = perPlace;
        this.advice = advice;
    }

    String title(String what) {
        return title.formatted(what);
    }

    public String advice() {
        return advice;
    }

    double days(int places) {
        return base + perPlace * Math.min(places, MOST_PLACES);
    }

    /** What has to happen to put a finding right. */
    public static Change of(Finding f) {
        Algorithm a = f.algorithm();
        String path = f.location().path();
        if (path.contains("!/")) {
            return LIBRARY;
        }
        if (path.startsWith("ssh://") || f.ruleId().equals("setting-ssh")) {
            return SSH;
        }
        if (MapBuilder.isCertificate(f)) {
            return CERTIFICATE;
        }
        boolean connection = path.contains("://") || path.equals(Location.INCOMING) || f.ruleId().matches("setting-(protocol|suite|group)");
        if (connection || a.family().equals("TLS") || a.family().equals("SSL") || f.api().equals("Diffie-Hellman parameters")) {
            return TLS;
        }
        if (MapBuilder.isKey(f)) {
            return KEY;
        }
        return switch (a.primitive()) {
            case SIGNATURE -> SIGNATURE;
            case HASH, MAC -> HASH;
            case KDF -> PASSWORD;
            default -> a.family().startsWith("PBES") ? PASSWORD : a.quantum() == QuantumStatus.VULNERABLE ? KEY_EXCHANGE : CIPHER;
        };
    }

    /** Whether it brings in post-quantum algorithms, which the platform must have first. */
    boolean needsPlatform() {
        return this == TLS || this == KEY_EXCHANGE || this == SIGNATURE || this == CERTIFICATE || this == KEY;
    }
}
