package io.cryptoatlas.benchmark;

import io.cryptoatlas.benchmark.Comparison.Key;
import io.cryptoatlas.benchmark.Comparison.Score;
import io.cryptoatlas.benchmark.Comparison.Use;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/** The rules that every tool in docs/comparison.md is scored with. */
class ComparisonTest {

    @Test
    void spellingsOfOneAlgorithmAreOneFamily() {
        for (List<String> same : List.of(List.of("SHA256withRSA", "RS256", "RSASSA-PKCS1-SHA-256", "rsa"), List.of("ES256", "ECDSA-P-256", "secp256r1", "X25519"),
                List.of("DESede/CBC/PKCS5Padding", "3DES", "TripleDES"), List.of("HMACSHA256", "HS256"), List.of("CRYSTALS-Kyber", "ML-KEM-768"))) {
            assertEquals(1, same.stream().map(Family::of).distinct().count(), same.toString());
        }
        assertFalse(Family.of("SHA-512").sameAs(Family.of("SHA-256")));
        assertFalse(Family.of("AES-256-CBC").sameAs(Family.of("DES")));
        assertFalse(Family.of("3DES").sameAs(Family.of("DES")));
    }

    @Test
    void aFindingCountsNearTheLineAndOnlyOnce() {
        Key key = new Key(Set.of(use("A.java", 10, "RSA"), use("A.java", 40, "RSA"), use("A.java", 60, "AES")), Set.of(), Set.of("A.java", "B.java"), false);

        Score near = score(key, use("A.java", 12, "SHA256withRSA"));
        assertEquals(1, near.named());
        assertEquals(1, near.right());

        Score where = score(key, use("A.java", 60, "DES"));
        assertEquals(1, where.places());
        assertEquals(0, where.named());
        assertEquals(List.of(use("A.java", 60, "DES")), where.wrong());
    }

    @Test
    void theLineThatChoosesTheAlgorithmCountsToo() {
        Key key = new Key(Set.of(use("A.java", 40, "MD5")), Set.of(), Set.of("A.java", "Names.java"), false);
        assertEquals(1, score(key, use("A.java", 5, "MD5")).named());
        Score elsewhere = score(key, use("Names.java", 5, "MD5"));
        assertEquals(0, elsewhere.named());
        assertEquals(0, elsewhere.judged());
    }

    @Test
    void buildingBlocksAndOpenPlacesAreNoMistakes() {
        Key key = new Key(Set.of(use("a.py", 10, "HMAC-SHA-256")), Set.of(new Use("a.py", 30, null)), Set.of("a.py"), false);
        assertEquals(0, score(key, use("a.py", 10, "SHA-256")).judged());
        assertEquals(0, score(key, use("a.py", 31, "RSA")).judged());
        assertEquals(1, score(key, use("a.py", 50, "RSA")).wrong().size());
    }

    private static Use use(String file, int line, String algorithm) {
        return new Use(file, line, Family.of(algorithm));
    }

    private static Score score(Key key, Use... reported) {
        return Comparison.score(key, Set.of(reported), u -> true);
    }
}
