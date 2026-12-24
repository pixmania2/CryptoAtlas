package io.cryptoatlas.core.export;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.cryptoatlas.core.algorithm.Algorithm;
import io.cryptoatlas.core.algorithm.Primitive;
import io.cryptoatlas.core.algorithm.QuantumStatus;
import io.cryptoatlas.core.model.Finding;
import io.cryptoatlas.core.model.ScanResult;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Writes a CycloneDX 1.7 CBOM. Each distinct algorithm is one component, and every place it is used is an
 * occurrence of that component. Unresolved calls are kept as an {@code unknown} component, never dropped.
 */
public final class CbomWriter {

    private static final Set<String> MODES = Set.of("cbc", "ecb", "ccm", "gcm", "cfb", "ofb", "ctr");
    private static final Set<String> PADDINGS = Set.of("pkcs5", "pkcs7", "pkcs1v15", "oaep", "raw");

    /** Families that CycloneDX 1.7 defines. Others are written without {@code algorithmFamily}. */
    private static final Set<String> FAMILIES = Set.of(
            "3DES", "AES", "ARIA", "Argon2", "BLAKE2", "BLAKE3", "BLS", "Blowfish", "CAMELLIA", "CAST5", "CAST6",
            "CMAC", "ChaCha20", "DES", "DSA", "ECDH", "ECDSA", "ECIES", "EdDSA", "ElGamal", "Falcon", "FFDH", "GOST",
            "HKDF", "HMAC", "HPKE", "IDEA", "LMS", "MD2", "MD4", "MD5", "ML-DSA", "ML-KEM", "MQV", "PBES1", "PBES2",
            "PBKDF1", "PBKDF2", "PBMAC1", "Poly1305", "RC2", "RC4", "RC5", "RC6", "RIPEMD", "RSAES-OAEP",
            "RSAES-PKCS1", "RSASSA-PKCS1", "RSASSA-PSS", "SEED", "SHA-1", "SHA-2", "SHA-3", "SLH-DSA", "SM2", "SM3",
            "SM4", "SM9", "Salsa20", "Serpent", "SipHash", "Skipjack", "Twofish", "Whirlpool", "XMSS", "bcrypt",
            "scrypt");

    private static final Map<String, String> CURVES = Map.of(
            "P-192", "nist/P-192", "P-224", "nist/P-224", "P-256", "nist/P-256", "P-384", "nist/P-384",
            "P-521", "nist/P-521", "secp256k1", "secg/secp256k1", "X25519", "other/Curve25519",
            "X448", "other/Curve448", "Ed25519", "other/Ed25519", "Ed448", "other/Ed448");

    private CbomWriter() {
    }

    public static String write(ScanResult result) {
        ObjectNode bom = Json.object();
        bom.put("$schema", "http://cyclonedx.org/schema/bom-1.7.schema.json");
        bom.put("bomFormat", "CycloneDX").put("specVersion", "1.7");
        bom.put("serialNumber", "urn:uuid:" + UUID.randomUUID()).put("version", 1);

        ObjectNode metadata = bom.putObject("metadata");
        metadata.put("timestamp", result.startedAt().toString());
        metadata.putObject("tools").putArray("components").addObject()
                .put("type", "application").put("name", "crypto-atlas").put("version", result.toolVersion());
        metadata.putObject("component").put("type", "application").put("name", result.target())
                .put("bom-ref", "scan-target");

        Map<String, List<Finding>> byAlgorithm = new TreeMap<>();
        for (Finding f : result.findings()) {
            Algorithm a = f.algorithm();
            String key = a.displayName() + "|" + a.primitive() + "|" + a.padding();
            byAlgorithm.computeIfAbsent(key, k -> new ArrayList<>()).add(f);
        }
        ArrayNode components = bom.putArray("components");
        int index = 0;
        for (List<Finding> uses : byAlgorithm.values()) {
            component(components.addObject(), uses, ++index);
        }
        return Json.write(bom);
    }

    private static void component(ObjectNode node, List<Finding> uses, int index) {
        Algorithm a = uses.getFirst().algorithm();
        node.put("type", "cryptographic-asset");
        node.put("bom-ref", "crypto-" + index);
        node.put("name", a.displayName());

        ArrayNode occurrences = node.putObject("evidence").putArray("occurrences");
        for (Finding f : uses) {
            occurrences.addObject()
                    .put("bom-ref", f.id())
                    .put("location", f.location().path())
                    .put("line", f.location().line())
                    .put("symbol", f.location().symbol())
                    .put("additionalContext", f.api() + " [" + f.resolution() + ", " + f.evidence() + ", " + f.context() + "]"
                            + f.proof().stream().map(e -> "; " + e.detail()).distinct().limit(6).collect(Collectors.joining()));
        }

        ObjectNode crypto = node.putObject("cryptoProperties");
        if (a.family().equals("TLS") || a.family().equals("SSL")) {
            crypto.put("assetType", "protocol");
            ObjectNode protocol = crypto.putObject("protocolProperties").put("type", "tls");
            if (a.mode() != null) {
                protocol.put("version", a.family().equals("SSL") ? "SSL " + a.mode() : a.mode());
            }
        } else {
            crypto.put("assetType", "algorithm");
            algorithm(crypto.putObject("algorithmProperties"), a);
        }

        ArrayNode properties = node.putArray("properties");
        properties.addObject().put("name", "cryptoatlas:quantum").put("value", a.quantum().name());
        properties.addObject().put("name", "cryptoatlas:classical").put("value", a.classical().name());
    }

    private static void algorithm(ObjectNode node, Algorithm a) {
        node.put("primitive", a.primitive().cycloneDx());
        if (FAMILIES.contains(a.family())) {
            node.put("algorithmFamily", a.family());
        }
        if (a.keyBits() != null) {
            node.put("parameterSetIdentifier", String.valueOf(a.keyBits()));
        }
        if (a.curve() != null && CURVES.containsKey(a.curve())) {
            node.put("ellipticCurve", CURVES.get(a.curve()));
        }
        if (a.mode() != null) {
            node.put("mode", MODES.contains(a.mode()) ? a.mode() : "other");
        }
        if (a.padding() != null) {
            node.put("padding", PADDINGS.contains(a.padding()) ? a.padding() : "other");
        }
        if (a.quantum() == QuantumStatus.VULNERABLE && a.primitive() != Primitive.UNKNOWN) {
            node.put("nistQuantumSecurityLevel", 0);
        }
    }
}
