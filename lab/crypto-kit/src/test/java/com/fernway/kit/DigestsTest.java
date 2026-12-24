package com.fernway.kit;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;

/** Test code. Its cryptography must be reported as test-only. */
class DigestsTest {

    void matchesTheJdk() throws GeneralSecurityException {
        MessageDigest.getInstance("MD2"); // AK090
        Digests.hex("SHA-224", new byte[0]);
    }
}
