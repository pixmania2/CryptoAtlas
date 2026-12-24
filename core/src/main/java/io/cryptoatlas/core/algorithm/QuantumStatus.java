package io.cryptoatlas.core.algorithm;

/** How an algorithm stands against a large quantum computer. */
public enum QuantumStatus {
    /** Broken by Shor's algorithm at every key size: RSA, finite-field and elliptic-curve cryptography. */
    VULNERABLE,
    /** No known quantum attack that matters in practice. */
    SAFE,
    /** Depends on something this evidence cannot show, such as the TLS group a server negotiates. */
    DEPENDS,
    /** The algorithm itself is not known. */
    UNKNOWN
}
