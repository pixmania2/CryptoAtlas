package io.cryptoatlas.collector.runtime;

import io.cryptoatlas.collector.code.CryptoRules;
import io.cryptoatlas.core.algorithm.Algorithm;
import io.cryptoatlas.core.algorithm.AlgorithmNames;
import io.cryptoatlas.core.algorithm.Primitive;
import io.cryptoatlas.core.model.CodeContext;
import io.cryptoatlas.core.model.Evidence;
import io.cryptoatlas.core.model.EvidenceLevel;
import io.cryptoatlas.core.model.Finding;
import io.cryptoatlas.core.model.Location;
import io.cryptoatlas.core.model.Resolution;
import jdk.jfr.consumer.RecordedClass;
import jdk.jfr.consumer.RecordedEvent;
import jdk.jfr.consumer.RecordedFrame;
import jdk.jfr.consumer.RecordedStackTrace;
import jdk.jfr.consumer.RecordingFile;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

/**
 * Reads Java Flight Recorder files. The JVM itself reports every {@code getInstance} call with the algorithm it was
 * given, so names that source cannot show are plain here. The program needs no change.
 */
public final class RecordingReader {

    /**
     * @param findings one per algorithm at each line that asked for it
     * @param services whether the recording can show {@code getInstance} calls at all
     */
    public record Result(List<Finding> findings, boolean services, List<String> notes) {
    }

    private record Key(Location location, String api, String name) {
    }

    private static final class Seen {
        int count;
        final Algorithm algorithm;
        final String detail;

        Seen(Algorithm algorithm, String detail) {
            this.algorithm = algorithm;
            this.detail = detail;
        }
    }

    /** Service types and the API and naming scheme each one belongs to. Others, such as KeyStore, are not algorithms. */
    private static final Map<String, String[]> SERVICES = Map.ofEntries(
            service("MessageDigest", "java.security.MessageDigest", "digest"),
            service("Signature", "java.security.Signature", "signature"),
            service("KeyPairGenerator", "java.security.KeyPairGenerator", "keyPair"),
            service("KeyFactory", "java.security.KeyFactory", "keyPair"),
            service("AlgorithmParameters", "java.security.AlgorithmParameters", "parameters"),
            service("AlgorithmParameterGenerator", "java.security.AlgorithmParameterGenerator", "parameters"),
            service("SecureRandom", "java.security.SecureRandom", "random"),
            service("Cipher", "javax.crypto.Cipher", "cipher"),
            service("Mac", "javax.crypto.Mac", "mac"),
            service("KeyGenerator", "javax.crypto.KeyGenerator", "secretKey"),
            service("SecretKeyFactory", "javax.crypto.SecretKeyFactory", "secretKeyFactory"),
            service("KeyAgreement", "javax.crypto.KeyAgreement", "keyAgreement"),
            service("KEM", "javax.crypto.KEM", "kem"),
            service("KDF", "javax.crypto.KDF", "kdf"),
            service("SSLContext", "javax.net.ssl.SSLContext", "protocol"));

    private static Map.Entry<String, String[]> service(String type, String api, String scheme) {
        return Map.entry(type, new String[] {api, scheme});
    }

    private static final int FIRST_CLIENT_PORT = 32768;

    private final UnaryOperator<String> sourceOf;
    private final Map<Key, Seen> seen = new LinkedHashMap<>();
    private final List<String> notes = new ArrayList<>();
    private boolean services;

    /** @param sourceOf turns a class name into the path of its source file, or null when it is not known */
    public RecordingReader(UnaryOperator<String> sourceOf) {
        this.sourceOf = sourceOf;
    }

    public Result read(List<Path> recordings) {
        for (Path file : recordings) {
            try (RecordingFile recording = new RecordingFile(file)) {
                boolean known = recording.readEventTypes().stream().anyMatch(t -> t.getName().equals("jdk.SecurityProviderService"));
                services |= known;
                if (!known) {
                    notes.add(file.getFileName() + " comes from a Java version that does not record algorithm requests");
                }
                while (recording.hasMoreEvents()) {
                    event(recording.readEvent());
                }
            } catch (IOException | RuntimeException e) {
                notes.add(file.getFileName() + " is not a Flight Recorder file this version can read");
            }
        }
        if (services && seen.isEmpty()) {
            notes.add("The recordings show no cryptography. Check that the jdk.SecurityProviderService event was switched on");
        }
        List<Finding> findings = new ArrayList<>();
        seen.forEach((key, s) -> {
            // To answer one request for "AES/GCM/NoPadding" the JVM can look up both that name and plain "AES".
            boolean lessDetailed = key.api.endsWith("Cipher.getInstance") && s.algorithm.mode() == null && seen.entrySet().stream().anyMatch(o ->
                    o.getKey().location.equals(key.location) && o.getKey().api.equals(key.api) && o.getValue().algorithm.mode() != null
                            && o.getValue().algorithm.family().equals(s.algorithm.family()));
            if (!lessDetailed) {
                findings.add(finding(key, s));
            }
        });
        return new Result(findings, services, notes);
    }

    private static Finding finding(Key key, Seen s) {
        boolean unknown = s.algorithm.primitive() == Primitive.UNKNOWN;
        String times = s.count == 1 ? "once" : s.count + " times";
        return new Finding(Finding.identity(key.location, key.api, key.name, 1), "runtime", key.api, s.algorithm, key.name,
                unknown ? Resolution.UNRESOLVED : Resolution.RESOLVED, EvidenceLevel.OBSERVED, CodeContext.PRODUCTION, key.location, true, List.of())
                .withProof(List.of(new Evidence(EvidenceLevel.OBSERVED, s.detail + ", seen " + times + " while the program ran", key.location)))
                .withSeenRunning(true);
    }

    private void event(RecordedEvent e) {
        switch (e.getEventType().getName()) {
            case "jdk.SecurityProviderService" -> service(e);
            case "jdk.TLSHandshake" -> handshake(e);
            case "jdk.X509Certificate" -> certificate(e);
            default -> {
            }
        }
    }

    private void service(RecordedEvent e) {
        String[] service = SERVICES.get(e.getString("type"));
        RecordedFrame caller = caller(e.getStackTrace());
        if (service == null || caller == null) {
            return; // the JDK asking itself, for example while it checks a signed jar
        }
        String name = e.getString("algorithm");
        List<Algorithm> read = CryptoRules.read(service[1], name);
        Algorithm algorithm = read.getFirst();
        if (service[1].equals("cipher") && !name.contains("/")) {
            // The JVM reports the provider's service, which for "AES/GCM/NoPadding" is only "AES". The mode is unknown,
            // which is not the same as the default mode that a program gets when it asks for "AES".
            algorithm = name.equalsIgnoreCase("RSA") ? AlgorithmNames.keyPair(name) : algorithm.withMode(null, null);
        }
        add(location(caller), service[0] + ".getInstance", name, algorithm,
                name + " from provider " + e.getString("provider"));
    }

    /**
     * The code that called {@code getInstance}, or null when that was the JDK itself. Frames are nearest first: the
     * provider lookup, then {@code getInstance}, then its caller.
     */
    private static RecordedFrame caller(RecordedStackTrace trace) {
        if (trace == null) {
            return null;
        }
        boolean entered = false;
        for (RecordedFrame frame : trace.getFrames()) {
            String type = frame.getMethod().getType().getName();
            if (type.startsWith("java.lang.reflect.") || type.startsWith("jdk.internal.reflect.") || type.startsWith("java.lang.invoke.")) {
                continue; // called by reflection, so the caller is further out
            }
            boolean lookup = type.startsWith("java.security.") || type.startsWith("javax.crypto.") || type.startsWith("javax.net.ssl.")
                    || type.startsWith("sun.security.jca.");
            if (lookup) {
                entered = true;
            } else {
                return entered && !isJdk(type) ? frame : null;
            }
        }
        return null;
    }

    private static boolean isJdk(String type) {
        return type.startsWith("java.") || type.startsWith("javax.") || type.startsWith("sun.") || type.startsWith("jdk.")
                || type.startsWith("com.sun.");
    }

    /** The nearest frame outside the JDK, for work the JDK does on behalf of the program, such as a TLS handshake. */
    private static RecordedFrame onBehalfOf(RecordedStackTrace trace) {
        return trace == null ? null : trace.getFrames().stream()
                .filter(f -> !isJdk(f.getMethod().getType().getName())).findFirst().orElse(null);
    }

    private Location location(RecordedFrame frame) {
        RecordedClass type = frame.getMethod().getType();
        String name = type.getName().replaceAll("/0x.*", "");
        String path = sourceOf.apply(name);
        if (path == null) {
            path = name.replace('.', '/').replaceAll("\\$.*", "") + ".java";
        }
        String simple = name.substring(name.lastIndexOf('.') + 1).replace('$', '.');
        String method = frame.getMethod().getName();
        String symbol = method.equals("<clinit>") ? simple : simple + "#" + (method.equals("<init>") ? "new" : method);
        return new Location(path, frame.getLineNumber(), symbol);
    }

    private void handshake(RecordedEvent e) {
        // A high port belongs to a client that connected to this program, and every client has another one.
        boolean incoming = e.getInt("peerPort") >= FIRST_CLIENT_PORT;
        String peer = incoming ? "clients" : e.getString("peerHost") + ":" + e.getInt("peerPort");
        RecordedFrame frame = onBehalfOf(e.getStackTrace());
        Location at = frame == null ? new Location(incoming ? Location.INCOMING : "tls://" + peer, 0, "TLS connection") : location(frame);
        String version = e.getString("protocolVersion");
        String suite = e.getString("cipherSuite");
        add(at, "TLS connection to " + peer, version, AlgorithmNames.protocol(version), "TLS connection to " + peer + " used " + version);
        AlgorithmNames.cipherSuite(suite).forEach((part, a) ->
                add(at, "TLS connection to " + peer, suite + " " + part, a, "TLS connection to " + peer + " used " + suite));
    }

    private void certificate(RecordedEvent e) {
        String subject = e.getString("subject");
        Location at = new Location("certificate:" + e.getString("serialNumber"), 0, subject);
        Algorithm key = AlgorithmNames.keyPair(e.getString("keyType"));
        int bits = e.getInt("keyLength");
        if (key.family().equals("EC") && bits > 0) {
            key = key.withCurve("P-" + bits);
        }
        add(at, "certificate " + subject, "key", bits > 0 ? key.withKeyBits(bits) : key, "certificate " + subject + " was used");
        add(at, "signature on certificate " + subject, "signature", AlgorithmNames.signature(e.getString("algorithm")),
                "certificate " + subject + " was used");
    }

    private void add(Location at, String api, String name, Algorithm algorithm, String detail) {
        seen.computeIfAbsent(new Key(at, api, name), k -> new Seen(algorithm, detail)).count++;
    }
}
