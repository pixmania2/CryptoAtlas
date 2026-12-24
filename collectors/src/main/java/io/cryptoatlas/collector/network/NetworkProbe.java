package io.cryptoatlas.collector.network;

import io.cryptoatlas.collector.config.KeyFiles;
import io.cryptoatlas.core.algorithm.Algorithm;
import io.cryptoatlas.core.algorithm.AlgorithmNames;
import io.cryptoatlas.core.algorithm.Primitive;
import io.cryptoatlas.core.algorithm.WireNames;
import io.cryptoatlas.core.model.CodeContext;
import io.cryptoatlas.core.model.Evidence;
import io.cryptoatlas.core.model.EvidenceLevel;
import io.cryptoatlas.core.model.Finding;
import io.cryptoatlas.core.model.Location;
import io.cryptoatlas.core.model.Resolution;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509ExtendedTrustManager;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.security.GeneralSecurityException;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Asks a TLS or SSH server which algorithms it accepts. The caller must make sure that the server may be asked. */
public final class NetworkProbe {

    /** @param notes what could not be learned */
    public record Result(List<Finding> findings, List<String> notes) {
    }

    private static final int TIMEOUT = 5_000;
    private static final Map<Integer, String> OLD_VERSIONS = new LinkedHashMap<>();

    static {
        OLD_VERSIONS.put(TlsWire.TLS_1_2, "TLSv1.2");
        OLD_VERSIONS.put(TlsWire.TLS_1_1, "TLSv1.1");
        OLD_VERSIONS.put(TlsWire.TLS_1_0, "TLSv1.0");
        OLD_VERSIONS.put(TlsWire.SSL_3_0, "SSLv3");
    }

    private final Map<String, Finding> findings = new LinkedHashMap<>();
    private final List<String> notes = new ArrayList<>();
    private final String endpoint;
    private final String host;
    private final int port;

    private NetworkProbe(String scheme, String host, int port) {
        this.endpoint = scheme + "://" + host + ":" + port;
        this.host = host;
        this.port = port;
    }

    /** @param address {@code host:port}, optionally with {@code ssh://} or {@code tls://} in front; port 22 means SSH */
    public static Result probe(String address) {
        String rest = address.replaceFirst("^\\w+://", "");
        int colon = rest.lastIndexOf(':');
        String host = colon < 0 ? rest : rest.substring(0, colon);
        boolean ssh = address.startsWith("ssh://") || rest.endsWith(":22");
        int port = colon < 0 ? ssh ? 22 : 443 : Integer.parseInt(rest.substring(colon + 1));
        NetworkProbe probe = new NetworkProbe(ssh ? "ssh" : "tls", host, port);
        try {
            if (ssh) {
                probe.ssh();
            } else {
                probe.tls();
            }
        } catch (IOException e) {
            probe.notes.add(probe.endpoint + " could not be checked: " + e.getMessage());
        }
        return new Result(List.copyOf(probe.findings.values()), probe.notes);
    }

    // ---------------------------------------------------------------- TLS

    private void tls() throws IOException {
        TlsWire wire = new TlsWire(host, port, TIMEOUT);
        boolean modern = modern(wire);
        X509Certificate certificate = null;
        boolean older = false;
        for (Map.Entry<Integer, String> version : OLD_VERSIONS.entrySet()) {
            List<Integer> refused = new ArrayList<>();
            boolean first = true;
            // Leave out each suite the server picks and ask again, until it has no more to offer.
            for (int i = 0; i < TlsWire.SUITES_12.size(); i++) {
                TlsWire.Reply reply;
                try {
                    reply = wire.ask(version.getKey(), TlsWire.without(TlsWire.SUITES_12.keySet(), refused), classicalGroups());
                } catch (TlsWire.Refused e) {
                    break;
                }
                String suite = TlsWire.SUITES_12.get(reply.suite());
                if (suite == null || refused.contains(reply.suite())) {
                    break;
                }
                older = true;
                if (first) {
                    add("TLS version", version.getValue(), AlgorithmNames.protocol(version.getValue()), "the server accepts " + version.getValue());
                }
                refused.add(reply.suite());
                suite(version.getValue(), suite, reply, first);
                if (certificate == null && reply.certificate() != null) {
                    certificate = parse(reply.certificate());
                }
                first = false;
            }
        }
        if (!modern && !older) {
            notes.add(endpoint + " refused every TLS version from SSL 3.0 to TLS 1.3");
            return;
        }
        certificate = certificate == null ? certificateByHandshake() : certificate;
        if (certificate != null) {
            certificate(certificate);
        }
    }

    private static List<Integer> classicalGroups() {
        return TlsWire.GROUPS.entrySet().stream().filter(g -> !g.getValue().contains("MLKEM")).map(Map.Entry::getKey).toList();
    }

    private boolean modern(TlsWire wire) throws IOException {
        TlsWire.Reply choice;
        try {
            choice = wire.ask(TlsWire.TLS_1_3, TlsWire.SUITES_13.keySet(), TlsWire.GROUPS.keySet());
        } catch (TlsWire.Refused e) {
            return false;
        }
        add("TLS version", "TLSv1.3", AlgorithmNames.protocol("TLSv1.3"), "the server accepts TLSv1.3");
        List<Integer> suites = new ArrayList<>();
        for (int i = 0; i < TlsWire.SUITES_13.size(); i++) {
            try {
                int suite = wire.ask(TlsWire.TLS_1_3, TlsWire.without(TlsWire.SUITES_13.keySet(), suites), TlsWire.GROUPS.keySet()).suite();
                String name = TlsWire.SUITES_13.get(suite);
                if (name == null || suites.contains(suite)) {
                    break;
                }
                AlgorithmNames.cipherSuite(name).values().forEach(a -> add("TLS 1.3 cipher", name, a,
                        "the server " + (suites.isEmpty() ? "prefers " : "accepts ") + name));
                suites.add(suite);
            } catch (TlsWire.Refused e) {
                break;
            }
        }
        for (Map.Entry<Integer, String> group : TlsWire.GROUPS.entrySet()) {
            boolean preferred = group.getKey().equals(choice.group());
            if (!preferred) {
                try {
                    wire.ask(TlsWire.TLS_1_3, TlsWire.SUITES_13.keySet(), List.of(group.getKey()));
                } catch (TlsWire.Refused e) {
                    continue;
                }
            }
            String name = group.getValue();
            add("TLS 1.3 key exchange", name, WireNames.tlsGroup(name), "the server " + (preferred ? "prefers " : "accepts ") + name);
        }
        return true;
    }

    private void suite(String version, String suite, TlsWire.Reply reply, boolean first) {
        String verb = "the server " + (first ? "prefers " : "accepts ") + suite + " with " + version;
        AlgorithmNames.cipherSuite(suite).forEach((part, a) -> {
            Algorithm exact = a;
            String raw = suite;
            if (part.equals("keyExchange") && reply.group() != null && TlsWire.GROUPS.containsKey(reply.group())) {
                raw = TlsWire.GROUPS.get(reply.group());
                exact = WireNames.tlsGroup(raw);
            } else if (part.equals("keyExchange") && reply.groupBits() > 0) {
                exact = a.withKeyBits(reply.groupBits());
            }
            add(part.equals("keyExchange") ? "TLS key exchange" : part.equals("authentication") ? "TLS authentication" : "TLS cipher", raw, exact, verb);
        });
    }

    private static X509Certificate parse(byte[] der) {
        try {
            return (X509Certificate) java.security.cert.CertificateFactory.getInstance("X.509")
                    .generateCertificate(new java.io.ByteArrayInputStream(der));
        } catch (GeneralSecurityException e) {
            return null;
        }
    }

    /** TLS 1.3 encrypts the certificate, so a full handshake is needed. The connection carries no data and is closed. */
    private X509Certificate certificateByHandshake() {
        try {
            SSLContext context = SSLContext.getInstance("TLS");
            Reader reader = new Reader();
            context.init(null, new TrustManager[] {reader}, null);
            try (Socket plain = new Socket()) {
                plain.connect(new InetSocketAddress(host, port), TIMEOUT);
                plain.setSoTimeout(TIMEOUT);
                try (SSLSocket socket = (SSLSocket) context.getSocketFactory().createSocket(plain, host, port, true)) {
                    socket.startHandshake();
                }
            } catch (IOException e) {
                if (reader.certificate == null) {
                    notes.add("The certificate of " + endpoint + " could not be read: " + e.getMessage());
                }
            }
            return reader.certificate;
        } catch (GeneralSecurityException e) {
            notes.add("The certificate of " + endpoint + " could not be read: " + e.getMessage());
            return null;
        }
    }

    /**
     * Takes note of the certificate and then refuses the connection. The probe reports what a server presents, valid or
     * not, and must never go on to talk to a server it has not verified.
     */
    private static final class Reader extends X509ExtendedTrustManager {
        private X509Certificate certificate;

        private void refuse(X509Certificate[] chain) throws java.security.cert.CertificateException {
            certificate = chain[0];
            throw new java.security.cert.CertificateException("Only reading the certificate");
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String type) throws java.security.cert.CertificateException {
            refuse(chain);
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String type, Socket socket) throws java.security.cert.CertificateException {
            refuse(chain);
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String type, SSLEngine engine) throws java.security.cert.CertificateException {
            refuse(chain);
        }

        @Override
        public void checkClientTrusted(X509Certificate[] chain, String type) throws java.security.cert.CertificateException {
            refuse(chain);
        }

        @Override
        public void checkClientTrusted(X509Certificate[] chain, String type, Socket socket) throws java.security.cert.CertificateException {
            refuse(chain);
        }

        @Override
        public void checkClientTrusted(X509Certificate[] chain, String type, SSLEngine engine) throws java.security.cert.CertificateException {
            refuse(chain);
        }

        @Override
        public X509Certificate[] getAcceptedIssuers() {
            return new X509Certificate[0];
        }
    }

    private void certificate(X509Certificate c) {
        String name = c.getSubjectX500Principal().getName();
        String print = KeyFiles.fingerprint(c.getPublicKey().getEncoded());
        Algorithm key = KeyFiles.of(c.getPublicKey());
        add("certificate " + name, key.displayName(), key, Evidence.withPublicKey(
                Evidence.withValidUntil("the server presents a certificate for " + name, KeyFiles.lastDay(c)), print));
        add("signature on certificate " + name, c.getSigAlgName(), AlgorithmNames.signature(c.getSigAlgName()),
                Evidence.withValidUntil("the certificate for " + name + " is signed with " + c.getSigAlgName(), KeyFiles.lastDay(c)));
    }

    // ---------------------------------------------------------------- SSH

    private void ssh() throws IOException {
        SshWire.Offer offer = SshWire.ask(host, port, TIMEOUT);
        ssh("SSH key exchange", offer.keyExchange());
        ssh("SSH host key", offer.hostKeys());
        ssh("SSH cipher", offer.ciphers());
        ssh("SSH MAC", offer.macs());
    }

    private void ssh(String api, List<String> names) {
        for (int i = 0; i < names.size(); i++) {
            add(api, names.get(i), WireNames.ssh(names.get(i)), "the server " + (i == 0 ? "lists first " : "accepts ") + names.get(i));
        }
    }

    // ---------------------------------------------------------------- findings

    private void add(String api, String raw, Algorithm a, String detail) {
        String key = api + "|" + a.displayName();
        Location at = new Location(endpoint, 0, api);
        Evidence evidence = new Evidence(EvidenceLevel.NEGOTIATED, detail, at);
        Finding known = findings.get(key);
        if (known != null) {
            List<Evidence> all = new ArrayList<>(known.proof());
            all.add(evidence);
            findings.put(key, known.withProof(all));
            return;
        }
        boolean unknown = a.primitive() == Primitive.UNKNOWN;
        findings.put(key, new Finding(Finding.identity(at, api, a.displayName(), 1), "network", api, a, raw,
                unknown ? Resolution.UNRESOLVED : Resolution.RESOLVED, EvidenceLevel.NEGOTIATED, CodeContext.PRODUCTION, at, true, List.of())
                .withProof(List.of(evidence)));
    }
}
