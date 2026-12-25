package com.fernway.records;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HexFormat;
import java.util.List;
import javax.crypto.SecretKey;
import org.junit.jupiter.api.Test;

class RecordsTest {

    /** A key as any object can be one, so that the test itself uses no cryptography. */
    private static final SecretKey KEY = new SecretKey() {
        @Override
        public String getAlgorithm() {
            return "AES";
        }

        @Override
        public String getFormat() {
            return "RAW";
        }

        @Override
        public byte[] getEncoded() {
            return HexFormat.of().parseHex("000102030405060708090a0b0c0d0e0f");
        }
    };

    @Test
    void opensWhatItSealed() throws Exception {
        RecordVault vault = new RecordVault(KEY);
        assertEquals("DE02 1203 0000", vault.open(vault.seal("DE02 1203 0000")));
    }

    @Test
    void opensAValueFromTheDatabase() throws Exception {
        assertEquals("DE02 1203 0000 0000 2020 51", new RecordVault(KEY).open("Eb13DcT4y1Ils5wM8mV3HmuKhZ2g8fAm4B8yInazDLE="));
    }

    @Test
    void aReceiptMatchesOnlyItsOwnNumber() {
        Receipts receipts = new Receipts();
        String number = receipts.number("42 EUR");
        assertTrue(receipts.matches("42 EUR", number));
        assertFalse(receipts.matches("43 EUR", number));
    }

    @Test
    void theFeedEndsTheWayThePartnerExpects() {
        assertEquals("a;1\nEND aa90603aae9cd4270e55849d18df3524\n", new PartnerFeed().close("a;1\n"));
    }

    /** The example of RFC 6455, section 1.3. */
    @Test
    void answersTheHandshakeOfTheStandard() throws Exception {
        assertEquals("s3pPLMBiTxaQ9kYGzzhZRbK+xOo=", new ChatHandshake().accept("dGhlIHNhbXBsZSBub25jZQ=="));
    }

    @Test
    void thePartnerPortStillOffersTheOldGroups() {
        List<String> groups = List.of(PartnerPort.parameters().getNamedGroups());
        assertArrayEquals(new String[] {"x25519", "secp256r1"}, groups.stream().filter(g -> !g.contains("MLKEM")).toArray());
    }
}
