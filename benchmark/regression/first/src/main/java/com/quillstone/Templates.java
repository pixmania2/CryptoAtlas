package com.quillstone;

import java.security.GeneralSecurityException;
import java.security.Signature;
import javax.crypto.Mac;

interface Names {
    String MAC = "HmacSHA384";

    default String signature() {
        return "SHA256withRSA";
    }
}

abstract class Template {
    protected abstract String algorithm();

    Signature sign() throws GeneralSecurityException {
        return Signature.getInstance(algorithm()); // AK509
    }
}

class EdgeTemplate extends Template {
    @Override
    protected String algorithm() {
        return "SHA512withECDSA";
    }
}

class PartnerTemplate extends Template {
    private static final String BASE = "with" + "DSA";

    @Override
    protected String algorithm() {
        return "SHA1" + BASE;
    }
}

class UsesNames implements Names {
    Mac mac() throws GeneralSecurityException {
        return Mac.getInstance(MAC); // AK510
    }

    Signature sign() throws GeneralSecurityException {
        return Signature.getInstance(signature()); // AK511
    }

    Runnable later() {
        return new Runnable() {
            private final String name = "HmacMD5";

            @Override
            public void run() {
                try {
                    Mac.getInstance(name); // AK512
                } catch (GeneralSecurityException e) {
                    throw new IllegalStateException(e);
                }
            }
        };
    }
}
