package com.quillstone;

import io.jsonwebtoken.Jwts;
import org.bouncycastle.crypto.digests.*;
import org.bouncycastle.crypto.engines.*;
import org.bouncycastle.crypto.modes.CBCBlockCipher;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;

import javax.xml.crypto.dsig.SignatureMethod;
import javax.xml.crypto.dsig.XMLSignatureFactory;
import java.security.PrivateKey;

class Tokens {

    private static final SignatureAlgorithm DEFAULT = SignatureAlgorithm.PS512; // AK526

    SignatureAlgorithm configured() {
        return DEFAULT;
    }

    MacAlgorithm shared() {
        return MacAlgorithm.HS512; // AK527
    }

    String issue(PrivateKey key) {
        return Jwts.builder().issuer("quillstone").signWith(key, Jwts.SIG.EdDSA).compact(); // AK528
    }

    SignatureMethod invoice(XMLSignatureFactory factory) throws Exception {
        return factory.newSignatureMethod(SignatureMethod.RSA_SHA256, null); // AK529
    }

    CBCBlockCipher legacy() {
        return new CBCBlockCipher(new DESedeEngine()); // AK530
    }

    GeneralDigest digest() {
        return new MD5Digest(); // AK531
    }

    SignatureMethod literal(XMLSignatureFactory factory) throws Exception {
        return factory.newSignatureMethod("http://www.w3.org/2000/09/xmldsig#rsa-sha1", null); // AK532
    }
}
