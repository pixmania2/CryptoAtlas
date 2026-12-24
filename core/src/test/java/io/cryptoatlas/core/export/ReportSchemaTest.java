package io.cryptoatlas.core.export;

import com.fasterxml.jackson.databind.JsonNode;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SchemaLocation;
import com.networknt.schema.SpecVersion;
import com.networknt.schema.ValidationMessage;
import io.cryptoatlas.core.algorithm.Algorithm;
import io.cryptoatlas.core.algorithm.AlgorithmNames;
import io.cryptoatlas.core.model.CodeContext;
import io.cryptoatlas.core.model.Coverage;
import io.cryptoatlas.core.model.Evidence;
import io.cryptoatlas.core.model.EvidenceLevel;
import io.cryptoatlas.core.model.Finding;
import io.cryptoatlas.core.model.Location;
import io.cryptoatlas.core.model.Resolution;
import io.cryptoatlas.core.model.ScanResult;
import io.cryptoatlas.core.model.Step;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/** Checks the reports against the published CycloneDX 1.7 and SARIF 2.1.0 schemas, so other tools can read them. */
class ReportSchemaTest {

    private static final ScanResult RESULT = everyKindOfAlgorithm();

    @Test
    void cbomFollowsTheCycloneDxSchema() throws Exception {
        assertValid("bom-1.7.schema.json", SpecVersion.VersionFlag.V7, CbomWriter.write(RESULT));
    }

    @Test
    void sarifFollowsItsSchema() throws Exception {
        assertValid("sarif-2.1.0.schema.json", SpecVersion.VersionFlag.V4, SarifWriter.write(RESULT));
    }

    @Test
    void anEmptyScanStillGivesValidReports() throws Exception {
        ScanResult empty = RESULT.withFindings(List.of());
        assertValid("bom-1.7.schema.json", SpecVersion.VersionFlag.V7, CbomWriter.write(empty));
        assertValid("sarif-2.1.0.schema.json", SpecVersion.VersionFlag.V4, SarifWriter.write(empty));
    }

    @Test
    void theSchemasRejectAWrongReport() throws Exception {
        String badPrimitive = CbomWriter.write(RESULT).replaceFirst("\"primitive\" : \"[a-z-]+\"", "\"primitive\" : \"magic\"");
        assertNotEquals(Set.of(), problems("bom-1.7.schema.json", SpecVersion.VersionFlag.V7, badPrimitive));
        String badLevel = SarifWriter.write(RESULT).replaceFirst("\"level\" : \"[a-z]+\"", "\"level\" : \"magic\"");
        assertNotEquals(Set.of(), problems("sarif-2.1.0.schema.json", SpecVersion.VersionFlag.V4, badLevel));
    }

    private static void assertValid(String schema, SpecVersion.VersionFlag version, String json) throws Exception {
        assertEquals(Set.of(), problems(schema, version, json));
    }

    private static Set<ValidationMessage> problems(String schema, SpecVersion.VersionFlag version, String json) throws Exception {
        JsonSchemaFactory factory = JsonSchemaFactory.getInstance(version, builder -> builder.schemaMappers(mappers ->
                mappers.mapPrefix("http://cyclonedx.org/schema/", "classpath:schema/")));
        JsonSchema validator = factory.getSchema(SchemaLocation.of("classpath:schema/" + schema));
        JsonNode document = Json.MAPPER.readTree(json);
        return validator.validate(document);
    }

    private static ScanResult everyKindOfAlgorithm() {
        List<Algorithm> algorithms = new ArrayList<>(List.of(
                AlgorithmNames.digest("MD5"), AlgorithmNames.mac("HmacSHA256"), AlgorithmNames.cipher("AES/GCM/NoPadding"),
                AlgorithmNames.cipher("RSA/ECB/OAEPWithSHA-256AndMGF1Padding"), AlgorithmNames.cipher("ChaCha20-Poly1305"),
                AlgorithmNames.signature("SHA256withRSA"), AlgorithmNames.signature("Ed25519"), AlgorithmNames.signature("ML-DSA-65"),
                AlgorithmNames.keyPair("EC").withCurve("P-256"), AlgorithmNames.keyPair("RSA").withKeyBits(2048),
                AlgorithmNames.keyAgreement("X25519"), AlgorithmNames.kem("ML-KEM-768"), AlgorithmNames.kdf("PBKDF2WithHmacSHA256"),
                AlgorithmNames.secretKeyFactory("PBEWithMD5AndDES"), AlgorithmNames.jose("ES256"), AlgorithmNames.protocol("TLSv1.2"),
                AlgorithmNames.random("SHA1PRNG"), AlgorithmNames.unknown("HomeMade"), AlgorithmNames.unknown(null)));
        algorithms.addAll(AlgorithmNames.cipherSuite("TLS_ECDHE_ECDSA_WITH_AES_256_GCM_SHA384").values());
        List<Finding> findings = new ArrayList<>();
        for (Algorithm a : algorithms) {
            Location at = new Location("src/main/java/A.java", findings.size() + 1, "A#run");
            boolean unknown = findings.size() % 5 == 4;
            findings.add(new Finding(Finding.identity(at, "api", a.displayName(), findings.size()), "rule", "api", a,
                    unknown ? null : a.displayName(), unknown ? Resolution.UNRESOLVED : Resolution.RESOLVED,
                    EvidenceLevel.DECLARED, CodeContext.PRODUCTION, at, true, List.of(new Step("field NAME", at))));
        }
        for (String path : List.of("conf/store.p12", "tls://localhost:443", "certificate:0a", "lib.jar!/org/acme/A.java")) { // places without a line
            Location at = new Location(path, 0, "certificate CN=a");
            findings.add(new Finding(Finding.identity(at, "api", "RSA", 1), "rule", "api", AlgorithmNames.keyPair("RSA"), "RSA", Resolution.RESOLVED,
                    EvidenceLevel.CONFIGURED, CodeContext.PRODUCTION, at, true, List.of())
                    .withProof(List.of(new Evidence(EvidenceLevel.CONFIGURED, "a certificate", at))));
        }
        Coverage coverage = new Coverage(1, List.of("Broken.java"), List.of(), Map.of("kt", 2));
        return new ScanResult("sample", "0.1.0", Instant.parse("2026-01-01T00:00:00Z"), 5, findings, coverage);
    }
}
