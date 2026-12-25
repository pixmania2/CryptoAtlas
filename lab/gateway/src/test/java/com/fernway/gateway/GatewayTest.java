package com.fernway.gateway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class GatewayTest {

    @Test
    void cacheKeysAndShardsDependOnTheirInput() {
        RequestFingerprint fingerprint = new RequestFingerprint();
        assertEquals(fingerprint.cacheKey("/pay/1"), fingerprint.cacheKey("/pay/1"));
        assertNotEquals(fingerprint.cacheKey("/pay/1"), fingerprint.cacheKey("/pay/2"));
        assertNotEquals(fingerprint.shard("northbank"), fingerprint.shard("oldmart"));
    }

    @Test
    void theClientCanStillReachPartnersWithTls12() throws Exception {
        var context = new TlsClient().context();
        context.init(null, null, null);
        assertTrue(List.of(context.getDefaultSSLParameters().getProtocols()).contains("TLSv1.2"));
    }
}
