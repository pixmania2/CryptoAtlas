package com.fernway.app;

import com.fernway.gateway.RequestFingerprint;
import com.fernway.gateway.WebhookSigner;
import com.fernway.identity.KeyExchange;
import com.fernway.identity.Passwords;
import com.fernway.kit.CipherFactory;
import com.fernway.kit.CipherSpec;
import com.fernway.kit.KeyPairs;
import com.fernway.ledger.LedgerHash;
import com.fernway.notifications.DailySummary;
import com.fernway.settlement.BatchDigest;

import java.nio.charset.StandardCharsets;

/** One round of the work that a payment service does. Most of Fernway is not called from here, on purpose. */
final class Shift {

    private final Plugins plugins;

    Shift() throws Exception {
        plugins = new Plugins();
        KeyPairs.partner();
    }

    void work() throws Exception {
        byte[] body = "payment 42".getBytes(StandardCharsets.UTF_8);
        new WebhookSigner().northbank("secret".getBytes(StandardCharsets.UTF_8), body);
        new RequestFingerprint().of("payment 42");
        new RequestFingerprint().cacheKey("/pay/42");
        new CipherFactory(CipherSpec.CARD).create();
        new KeyExchange().start();
        new Passwords().legacy("guess".toCharArray(), body);
        new LedgerHash().chain();
        new BatchDigest("SHA-384").hidden();
        new DailySummary().factory().apply(System.getProperty("fernway.summary", "SHA-1"));
        plugins.exportCipher();
        plugins.receiptMac();
        plugins.reflected();
    }
}
