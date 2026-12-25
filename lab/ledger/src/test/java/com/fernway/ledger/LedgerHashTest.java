package com.fernway.ledger;

import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.Arrays;
import org.junit.jupiter.api.Test;

class LedgerHashTest {

    @Test
    void differentEntriesHaveDifferentHashes() {
        assertFalse(Arrays.equals(hash("a"), hash("b")));
    }

    private static byte[] hash(String entry) {
        var digest = new LedgerHash().old();
        digest.update(entry.getBytes(), 0, entry.length());
        byte[] result = new byte[digest.getDigestSize()];
        digest.doFinal(result, 0);
        return result;
    }
}
