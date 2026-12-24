package io.cryptoatlas.core.risk;

/** Why a use of cryptography is a problem. The three need different action, so their scores are never mixed up. */
public enum Threat {
    /** Someone records the data today and reads it once a quantum computer can. */
    READ_LATER,
    /** A quantum computer lets someone forge a signature or certificate that is still trusted by then. */
    FORGED_LATER,
    /** It can be broken, or is no longer allowed, without a quantum computer. */
    WEAK_TODAY
}
