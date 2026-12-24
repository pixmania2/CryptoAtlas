package org.larkfield;

import java.security.GeneralSecurityException;
import java.util.Map;
import java.util.function.Supplier;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import org.bouncycastle.crypto.BlockCipher;
import org.bouncycastle.crypto.engines.AESEngine;
import org.bouncycastle.crypto.engines.BlowfishEngine;
import org.bouncycastle.crypto.Signer;
import org.bouncycastle.crypto.signers.RSADigestSigner;
import org.bouncycastle.crypto.digests.SHA512Digest;
import org.springframework.beans.factory.annotation.Value;

public class Registry {

    enum Suite {
        OLD { @Override String mac() { return "HmacMD5"; } },
        NEW { @Override String mac() { return "HmacSHA512"; } };

        abstract String mac();
    }

    private final String cipher;

    public Registry(@Value("${lark.cipher}") String cipher) {
        this.cipher = cipher;
    }

    Cipher injected() throws GeneralSecurityException {
        return Cipher.getInstance(cipher); // AK612
    }

    Mac mac(Suite suite) throws GeneralSecurityException {
        return Mac.getInstance(suite.mac()); // AK613
    }

    Mac oldMac() throws GeneralSecurityException {
        return Mac.getInstance(Suite.OLD.mac()); // AK614
    }

    private static final Map<String, Supplier<BlockCipher>> ENGINES = Map.of(
            "aes", AESEngine::newInstance, // AK615
            "blowfish", BlowfishEngine::new); // AK616

    BlockCipher engine(String name) {
        return ENGINES.get(name).get();
    }

    Signer signer() {
        return new RSADigestSigner(new SHA512Digest()); // AK617
    }

    static class Setter {
        private String algorithm;

        public void setAlgorithm(String algorithm) {
            this.algorithm = algorithm;
        }

        Mac open() throws GeneralSecurityException {
            return Mac.getInstance(algorithm); // AK618
        }
    }

    void wire() throws GeneralSecurityException {
        Setter setter = new Setter();
        setter.setAlgorithm("HmacSHA224");
        setter.open();
    }
}
