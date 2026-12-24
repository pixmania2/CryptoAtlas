package com.fernway.kit;

import javax.crypto.Cipher;
import java.security.GeneralSecurityException;

/** Two hops from the name to the call: callers pick a spec, the spec holds the transformation. */
public class CipherFactory {

    private final CipherSpec spec;

    public CipherFactory(CipherSpec spec) {
        this.spec = spec;
    }

    public Cipher create() throws GeneralSecurityException {
        return Cipher.getInstance(spec.transformation()); // AK007
    }
}
