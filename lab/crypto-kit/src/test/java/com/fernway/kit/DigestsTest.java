package com.fernway.kit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import org.junit.jupiter.api.Test;

/** Test code. Its cryptography must be reported as test-only. */
class DigestsTest {

    @Test
    void matchesTheJdk() throws GeneralSecurityException {
        MessageDigest.getInstance("MD2"); // AK090
        assertEquals(56, Digests.hex("SHA-224", new byte[0]).length());
    }

    @Test
    void aChecksumDependsOnTheData() {
        assertEquals(Digests.checksum(new byte[] {1}), Digests.checksum(new byte[] {1}));
        assertNotEquals(Digests.checksum(new byte[] {1}), Digests.checksum(new byte[] {2}));
    }
}
