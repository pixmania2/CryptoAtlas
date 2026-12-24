package com.fernway.ledger;

import org.bouncycastle.crypto.digests.SHA1Digest;
import org.bouncycastle.crypto.digests.SHA256Digest;
import org.bouncycastle.crypto.engines.AESEngine;
import org.bouncycastle.crypto.engines.RSAEngine;
import org.bouncycastle.crypto.generators.RSAKeyPairGenerator;
import org.bouncycastle.crypto.macs.HMac;
import org.bouncycastle.crypto.modes.GCMBlockCipher;
import org.bouncycastle.crypto.signers.ECDSASigner;
import org.bouncycastle.crypto.signers.Ed25519Signer;

/** Direct BouncyCastle use, which never touches the Java platform's crypto API. */
public class LedgerHash {

    public SHA1Digest old() {
        return new SHA1Digest(); // AK056
    }

    public HMac chain() {
        return new HMac(new SHA256Digest()); // AK057
    }

    public GCMBlockCipher block() {
        return (GCMBlockCipher) GCMBlockCipher.newInstance(AESEngine.newInstance()); // AK058
    }

    public RSAEngine rsa() {
        return new RSAEngine(); // AK059
    }

    public RSAKeyPairGenerator pairs() {
        return new RSAKeyPairGenerator(); // AK060
    }

    public Object signer(boolean edwards) {
        return edwards
                ? new Ed25519Signer() // AK061
                : new ECDSASigner(); // AK062
    }
}
