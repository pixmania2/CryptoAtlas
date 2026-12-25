package com.fernway.kit;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.security.GeneralSecurityException;
import org.junit.jupiter.api.Test;

class KeyPairsTest {

    @Test
    void makesKeysForPartners() throws GeneralSecurityException {
        assertEquals("RSA", KeyPairs.partner().getPublic().getAlgorithm());
    }
}
