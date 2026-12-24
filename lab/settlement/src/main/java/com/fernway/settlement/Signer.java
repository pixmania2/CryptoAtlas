package com.fernway.settlement;

/** An interface with two implementations; only the caller decides which one runs. */
public interface Signer {

    String algorithm();

    class Current implements Signer {
        @Override
        public String algorithm() {
            return "SHA512withRSA";
        }
    }

    class PostQuantum implements Signer {
        @Override
        public String algorithm() {
            return "ML-DSA";
        }
    }
}
