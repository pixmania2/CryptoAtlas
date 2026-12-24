package io.cryptoatlas.collector.config;

import io.cryptoatlas.core.algorithm.Algorithm;
import io.cryptoatlas.core.algorithm.AlgorithmNames;

import javax.crypto.SecretKey;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.AlgorithmParameters;
import java.security.GeneralSecurityException;
import java.security.Key;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.interfaces.DSAKey;
import java.security.interfaces.ECKey;
import java.security.interfaces.RSAKey;
import java.security.interfaces.XECKey;
import java.security.spec.NamedParameterSpec;
import java.security.spec.PSSParameterSpec;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads certificates, keys and key stores. Only the kind of key, its size and a fingerprint of the public part are
 * kept. Private key bytes and passwords never leave this class.
 */
public final class KeyFiles {

    /**
     * @param what        what the entry is, such as {@code certificate CN=payments.example}
     * @param algorithm   the algorithm, or an unknown one when the key is encrypted
     * @param fingerprint SHA-256 of the public key; null when there is no public part to read
     * @param line        line in a text file, or 0
     */
    record Entry(String what, Algorithm algorithm, String fingerprint, int line) {
    }

    record Contents(List<Entry> entries, String problem) {
        static Contents of(List<Entry> entries) {
            return new Contents(entries, null);
        }
    }

    static final String LOCKED = "a key store that is locked with a password not found in the settings";

    private static final Pattern PEM = Pattern.compile("-----BEGIN ([A-Z0-9 .]+)-----(.*?)-----END \\1-----", Pattern.DOTALL);
    private static final Pattern SSH_PUBLIC = Pattern.compile("^(?:\\S+ )?((?:ssh|ecdsa|sk-ssh|sk-ecdsa)-[\\w@.-]+) ([A-Za-z0-9+/=]+)", Pattern.MULTILINE);
    /** Object identifiers of private keys that have no simpler reader. */
    private static final Map<String, String> KEY_TYPES = Map.of(
            "1.2.840.113549.1.1.1", "RSA", "1.2.840.113549.1.1.10", "RSASSA-PSS", "1.2.840.10040.4.1", "DSA",
            "1.2.840.10045.2.1", "EC", "1.3.101.110", "X25519", "1.3.101.111", "X448", "1.3.101.112", "Ed25519",
            "1.3.101.113", "Ed448", "1.2.840.113549.1.3.1", "DH");
    private static final Map<String, String> POST_QUANTUM = Map.of(
            "2.16.840.1.101.3.4.3.17", "ML-DSA-44", "2.16.840.1.101.3.4.3.18", "ML-DSA-65", "2.16.840.1.101.3.4.3.19", "ML-DSA-87",
            "2.16.840.1.101.3.4.4.1", "ML-KEM-512", "2.16.840.1.101.3.4.4.2", "ML-KEM-768", "2.16.840.1.101.3.4.4.3", "ML-KEM-1024");
    private static final Map<String, String> SIGNATURES = Map.of(
            "1.2.840.113549.1.1.5", "SHA1withRSA", "1.2.840.113549.1.1.11", "SHA256withRSA", "1.2.840.113549.1.1.12", "SHA384withRSA",
            "1.2.840.113549.1.1.13", "SHA512withRSA", "1.2.840.113549.1.1.10", "RSASSA-PSS", "1.2.840.10045.4.3.2", "SHA256withECDSA",
            "1.2.840.10045.4.3.3", "SHA384withECDSA", "1.2.840.10045.4.3.4", "SHA512withECDSA", "1.3.101.112", "Ed25519");
    private static final Map<String, String> CURVES = Map.of(
            "1.2.840.10045.3.1.7", "P-256", "1.3.132.0.34", "P-384", "1.3.132.0.35", "P-521", "1.3.132.0.10", "secp256k1",
            "1.3.132.0.33", "P-224", "1.2.840.10045.3.1.1", "P-192");

    private KeyFiles() {
    }

    // ---------------------------------------------------------------- text

    static Contents pem(String text) {
        List<Entry> entries = new ArrayList<>();
        String problem = null;
        Matcher m = PEM.matcher(text);
        while (m.find()) {
            int line = 1 + (int) text.substring(0, m.start()).chars().filter(c -> c == '\n').count();
            try {
                boolean encrypted = m.group(2).contains("ENCRYPTED");
                byte[] der = encrypted ? new byte[0] : Base64.getMimeDecoder().decode(m.group(2));
                switch (m.group(1)) {
                    case "CERTIFICATE", "TRUSTED CERTIFICATE", "X509 CERTIFICATE" -> entries.addAll(certificate(der, line));
                    case "RSA PRIVATE KEY" -> entries.add(encrypted ? locked("RSA private key", AlgorithmNames.keyPair("RSA"), line)
                            : new Entry("private key", rsa(new Der(der).sequence().skip().integer()), null, line));
                    case "EC PRIVATE KEY" -> entries.add(encrypted ? locked("EC private key", AlgorithmNames.keyPair("EC"), line)
                            : new Entry("private key", sec1(der), null, line));
                    case "DSA PRIVATE KEY" -> entries.add(new Entry("private key", encrypted ? AlgorithmNames.keyPair("DSA")
                            : AlgorithmNames.keyPair("DSA").withKeyBits(new Der(der).sequence().skip().integer().bitLength()), null, line));
                    case "PRIVATE KEY" -> entries.add(new Entry("private key", pkcs8(der), null, line));
                    case "ENCRYPTED PRIVATE KEY" -> entries.add(locked("encrypted private key", AlgorithmNames.unknown(null), line));
                    case "OPENSSH PRIVATE KEY" -> entries.add(new Entry("SSH private key", openssh(der), null, line));
                    case "PUBLIC KEY" -> entries.add(new Entry("public key", spki(der), fingerprint(der), line));
                    case "RSA PUBLIC KEY" -> entries.add(new Entry("public key", rsa(new Der(der).sequence().integer()), null, line));
                    case "DH PARAMETERS", "X9.42 DH PARAMETERS" -> entries.add(new Entry("Diffie-Hellman parameters", AlgorithmNames.keyAgreement("DH")
                            .withKeyBits(new Der(der).sequence().integer().bitLength()), null, line));
                    case "CERTIFICATE REQUEST", "NEW CERTIFICATE REQUEST" -> entries.addAll(request(der, line));
                    default -> {
                    }
                }
                Matcher cipher = Pattern.compile("DEK-Info: (AES-\\d+-\\w+|DES-EDE3-CBC|DES-CBC)").matcher(m.group(2));
                if (cipher.find()) {
                    entries.add(new Entry("password protection of a private key", Commands.encryption(cipher.group(1).toLowerCase(Locale.ROOT)), null, line));
                }
            } catch (RuntimeException | GeneralSecurityException e) {
                problem = "a damaged or unusual " + m.group(1).toLowerCase() + " block";
            }
        }
        return new Contents(entries, problem);
    }

    private static Entry locked(String what, Algorithm algorithm, int line) {
        return new Entry(what, algorithm, null, line);
    }

    /** {@code id_ed25519.pub}, {@code authorized_keys} and {@code known_hosts}. */
    static List<Entry> sshPublicKeys(String text) {
        List<Entry> entries = new ArrayList<>();
        Matcher m = SSH_PUBLIC.matcher(text);
        while (m.find()) {
            int line = 1 + (int) text.substring(0, m.start()).chars().filter(c -> c == '\n').count();
            try {
                byte[] blob = Base64.getDecoder().decode(m.group(2));
                entries.add(new Entry("SSH public key", sshKey(new Wire(blob)), fingerprint(blob), line));
            } catch (RuntimeException e) {
                // not a key after all, only a line that looks like one
            }
        }
        return entries;
    }

    // ---------------------------------------------------------------- binary

    static Contents certificates(byte[] der) {
        try {
            return Contents.of(certificate(der, 0));
        } catch (GeneralSecurityException e) {
            return new Contents(List.of(), "not a certificate this version can read");
        }
    }

    /** Opens a key store with each password in turn. Certificates in a JKS file can be read without one. */
    static Contents keyStore(byte[] file, Collection<String> passwords) {
        List<char[]> attempts = new ArrayList<>();
        attempts.add(null);
        attempts.add(new char[0]);
        attempts.add("changeit".toCharArray()); // what Java's documentation uses
        passwords.forEach(p -> attempts.add(p.toCharArray()));
        String type = file.length > 3 && file[0] == (byte) 0xFE && file[1] == (byte) 0xED ? "JKS"
                : file.length > 3 && file[0] == (byte) 0xCE && file[1] == (byte) 0xCE ? "JCEKS" : "PKCS12";
        Contents unnamed = null;
        for (char[] password : attempts) {
            try {
                KeyStore store = KeyStore.getInstance(type);
                store.load(new ByteArrayInputStream(file), password);
                List<Entry> entries = new ArrayList<>();
                boolean named = false;
                for (String alias : Collections.list(store.aliases())) {
                    Certificate certificate = store.getCertificate(alias);
                    if (certificate instanceof X509Certificate x) {
                        entries.addAll(certificate(x, 0));
                        named = true;
                    } else if (certificate == null) { // a secret key, or a certificate this password does not open
                        Entry secret = secretKey(store, alias, password);
                        named |= secret != null;
                        entries.add(secret != null ? secret : new Entry("entry " + alias, AlgorithmNames.unknown(null), null, 0));
                    }
                }
                if (named || store.size() == 0 && (password != null || !type.equals("PKCS12"))) {
                    return Contents.of(entries);
                }
                if (!entries.isEmpty() && password != null) {
                    unnamed = Contents.of(entries);
                }
            } catch (GeneralSecurityException | IOException | RuntimeException e) {
                // wrong password, so try the next one
            }
        }
        return unnamed != null ? unnamed : new Contents(List.of(), LOCKED);
    }

    /** Kind and size of a symmetric key, or null when this password does not open it. */
    private static Entry secretKey(KeyStore store, String alias, char[] password) {
        try {
            if (store.getKey(alias, password) instanceof SecretKey key && key.getEncoded() != null) {
                Algorithm a = AlgorithmNames.secretKey(key.getAlgorithm());
                return new Entry("secret key " + alias, a.family().equals("AES") ? a.withKeyBits(key.getEncoded().length * 8) : a, null, 0);
            }
        } catch (GeneralSecurityException | RuntimeException e) {
            // another password may open it
        }
        return null;
    }

    private static List<Entry> certificate(byte[] der, int line) throws GeneralSecurityException {
        List<Entry> entries = new ArrayList<>();
        for (Certificate c : CertificateFactory.getInstance("X.509").generateCertificates(new ByteArrayInputStream(der))) {
            entries.addAll(certificate((X509Certificate) c, line));
        }
        return entries;
    }

    private static List<Entry> certificate(X509Certificate c, int line) {
        String name = c.getSubjectX500Principal().getName();
        String print = fingerprint(c.getPublicKey().getEncoded());
        return List.of(new Entry("certificate " + name, of(c.getPublicKey()), print, line),
                new Entry("signature on certificate " + name, signature(c), print, line));
    }

    private static Algorithm signature(X509Certificate c) {
        Algorithm a = AlgorithmNames.signature(c.getSigAlgName());
        if (a.family().equals("RSASSA-PSS") && c.getSigAlgParams() != null) {
            try {
                AlgorithmParameters parameters = AlgorithmParameters.getInstance("RSASSA-PSS");
                parameters.init(c.getSigAlgParams());
                return a.withDigest(parameters.getParameterSpec(PSSParameterSpec.class).getDigestAlgorithm());
            } catch (GeneralSecurityException | IOException e) {
                return a; // the hash stays unknown
            }
        }
        return a;
    }

    public static String fingerprint(byte[] publicKey) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(publicKey));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Every Java platform must provide SHA-256", e);
        }
    }

    // ---------------------------------------------------------------- key kinds and sizes

    public static Algorithm of(PublicKey key) {
        return of((Key) key);
    }

    private static Algorithm of(Key key) {
        return switch (key) {
            case RSAKey r -> rsa(r.getModulus());
            case ECKey e -> spki(key.getEncoded());
            case DSAKey d when d.getParams() != null -> AlgorithmNames.keyPair("DSA").withKeyBits(d.getParams().getP().bitLength());
            case XECKey x when x.getParams() instanceof NamedParameterSpec n -> AlgorithmNames.keyPair(n.getName());
            default -> spki(key.getEncoded());
        };
    }

    private static Algorithm rsa(BigInteger modulus) {
        return AlgorithmNames.keyPair("RSA").withKeyBits(modulus.bitLength());
    }

    private static Algorithm ec(String curveId) {
        String curve = CURVES.get(curveId);
        Algorithm a = AlgorithmNames.keyPair("EC");
        return curve == null ? a : a.withCurve(curve).withKeyBits(AlgorithmNames.curveBits(curve));
    }

    private static Algorithm spki(byte[] der) {
        Der info = new Der(der).sequence();
        Der algorithm = info.sequence();
        String id = algorithm.objectId();
        if (isRsa(id)) {
            return rsa(new Der(info.bits()).sequence().integer());
        }
        return byId(id, algorithm);
    }

    private static Algorithm pkcs8(byte[] der) {
        Der info = new Der(der).sequence().skip();
        Der algorithm = info.sequence();
        String id = algorithm.objectId();
        if (isRsa(id)) {
            return rsa(new Der(info.octets()).sequence().skip().integer());
        }
        return byId(id, algorithm);
    }

    private static boolean isRsa(String id) {
        String type = KEY_TYPES.get(id);
        return "RSA".equals(type) || "RSASSA-PSS".equals(type); // the same kind of key, allowed to sign only
    }

    private static Algorithm byId(String id, Der parameters) {
        if (POST_QUANTUM.containsKey(id)) {
            return AlgorithmNames.keyPair(POST_QUANTUM.get(id));
        }
        String type = KEY_TYPES.get(id);
        if (type == null) {
            return AlgorithmNames.unknown(id);
        }
        return switch (type) {
            case "EC" -> parameters.isObjectId() ? ec(parameters.objectId()) : AlgorithmNames.keyPair("EC");
            case "DSA", "DH" -> AlgorithmNames.keyPair(type).withKeyBits(parameters.sequence().integer().bitLength());
            default -> AlgorithmNames.keyPair(type);
        };
    }

    private static Algorithm sec1(byte[] der) {
        Der key = new Der(der).sequence().skip().skip();
        return key.isContext(0) ? ec(key.context().objectId()) : AlgorithmNames.keyPair("EC");
    }

    private static List<Entry> request(byte[] der, int line) {
        Der outer = new Der(der).sequence();
        byte[] key = outer.sequence().skip().skip().raw();
        String signature = SIGNATURES.get(outer.sequence().objectId());
        List<Entry> entries = new ArrayList<>(List.of(new Entry("certificate request", spki(key), fingerprint(key), line)));
        if (signature != null) {
            entries.add(new Entry("signature on certificate request", AlgorithmNames.signature(signature), fingerprint(key), line));
        }
        return entries;
    }

    private static Algorithm openssh(byte[] file) {
        Wire in = new Wire(file);
        in.position = "openssh-key-v1\0".length();
        in.next();
        in.next();
        in.next();
        in.number();
        return sshKey(new Wire(in.next()));
    }

    private static Algorithm sshKey(Wire key) {
        String type = new String(key.next(), StandardCharsets.US_ASCII);
        if (type.contains("-cert-v01@")) {
            key.next(); // an SSH certificate puts a random value before the key
        }
        if (type.equals("ssh-rsa")) {
            key.next();
            return rsa(new BigInteger(key.next()));
        }
        if (type.equals("ssh-dss")) {
            return AlgorithmNames.keyPair("DSA").withKeyBits(new BigInteger(key.next()).bitLength());
        }
        if (type.contains("ed25519")) {
            return AlgorithmNames.keyPair("Ed25519");
        }
        String curve = AlgorithmNames.curve(new String(key.next(), StandardCharsets.US_ASCII));
        return AlgorithmNames.keyPair("EC").withCurve(curve).withKeyBits(AlgorithmNames.curveBits(curve));
    }

    /** Length-prefixed fields, as SSH writes them. */
    private static final class Wire {
        private final byte[] data;
        private int position;

        Wire(byte[] data) {
            this.data = data;
        }

        int number() {
            int value = new BigInteger(1, java.util.Arrays.copyOfRange(data, position, position + 4)).intValueExact();
            position += 4;
            return value;
        }

        byte[] next() {
            int length = number();
            if (length < 0 || position + length > data.length) {
                throw new IllegalArgumentException("Field runs past the end");
            }
            position += length;
            return java.util.Arrays.copyOfRange(data, position - length, position);
        }
    }
}
