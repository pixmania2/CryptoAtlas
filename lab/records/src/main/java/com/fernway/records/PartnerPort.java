package com.fernway.records;

import javax.net.ssl.SSLParameters;

/** TLS settings of the port where partners deliver records. */
public final class PartnerPort {

    private PartnerPort() {
    }

    public static SSLParameters parameters() {
        SSLParameters parameters = new SSLParameters();
        parameters.setNamedGroups(new String[] {"x25519", "secp256r1"}); // AK112
        return parameters;
    }
}
