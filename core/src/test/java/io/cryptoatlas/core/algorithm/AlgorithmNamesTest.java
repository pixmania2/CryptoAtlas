package io.cryptoatlas.core.algorithm;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AlgorithmNamesTest {

    @ParameterizedTest
    @CsvSource({
            "MD5, MD5, BROKEN",
            "SHA1, SHA-1, DEPRECATED",
            "SHA-256, SHA-256, OK",
            "sha512, SHA-512, OK",
            "SHA-512/256, SHA-512/256, OK",
            "SHA3-384, SHA3-384, OK"})
    void readsDigests(String raw, String name, ClassicalStatus today) {
        assertEquals(name, AlgorithmNames.digest(raw).displayName());
        assertEquals(today, AlgorithmNames.digest(raw).classical());
    }

    @ParameterizedTest
    @CsvSource({
            "AES/GCM/NoPadding, AES-GCM",
            "AES, AES-ECB",
            "DESede/CBC/PKCS5Padding, 3DES-CBC",
            "RSA/ECB/PKCS1Padding, RSAES-PKCS1"})
    void readsCiphersIncludingTheDefaultsJavaFillsIn(String raw, String name) {
        assertEquals(name, AlgorithmNames.cipher(raw).displayName());
    }

    @ParameterizedTest
    @CsvSource({
            "SHA256withRSA, RSASSA-PKCS1-SHA-256, VULNERABLE",
            "SHA384withECDSA, ECDSA-SHA-384, VULNERABLE",
            "Ed25519, EdDSA-Ed25519, VULNERABLE",
            "ML-DSA-65, ML-DSA-65, SAFE"})
    void readsSignatures(String raw, String name, QuantumStatus quantum) {
        assertEquals(name, AlgorithmNames.signature(raw).displayName());
        assertEquals(quantum, AlgorithmNames.signature(raw).quantum());
    }

    @Test
    void splitsACipherSuiteIntoItsParts() {
        Set<String> names = Set.copyOf(AlgorithmNames.cipherSuite("TLS_ECDHE_RSA_WITH_AES_128_GCM_SHA256").values().stream()
                .map(Algorithm::displayName).toList());
        assertEquals(true, names.contains("AES-128-GCM"), names::toString);
        assertEquals(true, names.stream().anyMatch(n -> n.startsWith("ECDH")), names::toString);
    }

    @Test
    void doesNotClaimToKnowAnUnfamiliarName() {
        assertEquals(QuantumStatus.UNKNOWN, AlgorithmNames.cipher("HomeMadeCipher").quantum());
    }
}
