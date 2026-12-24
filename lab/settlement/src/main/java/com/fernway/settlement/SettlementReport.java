package com.fernway.settlement;

import org.bouncycastle.operator.ContentSigner;
import org.bouncycastle.operator.OperatorCreationException;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;

import java.security.GeneralSecurityException;
import java.security.PrivateKey;
import java.security.Signature;

public class SettlementReport {

    private static final String HASH = "sha256";

    public Signature either(Signer signer) throws GeneralSecurityException {
        return Signature.getInstance(signer.algorithm()); // AK077
    }

    public Signature only() throws GeneralSecurityException {
        Signer signer = new Signer.PostQuantum();
        return Signature.getInstance(signer.algorithm()); // AK078
    }

    public ContentSigner certificate(PrivateKey key) throws OperatorCreationException {
        return new JcaContentSignerBuilder(HASH.toUpperCase() + "withDSA").build(key); // AK079
    }
}
