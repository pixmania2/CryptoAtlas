package com.fernway.gateway;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import java.io.IOException;
import java.security.GeneralSecurityException;

public class TlsClient {

    private static final String[] OLD_PROTOCOLS = {"TLSv1.1", "TLSv1.2"};

    public SSLContext context() throws GeneralSecurityException {
        return SSLContext.getInstance("TLSv1.2"); // AK010
    }

    public SSLSocket mainframe(SSLContext context) throws IOException {
        SSLSocket socket = (SSLSocket) context.getSocketFactory().createSocket("mainframe.fernway.example", 8443);
        socket.setEnabledProtocols(OLD_PROTOCOLS); // AK011
        socket.setEnabledCipherSuites(new String[] {"TLS_RSA_WITH_AES_128_CBC_SHA"}); // AK012
        return socket;
    }

    public SSLParameters modern() {
        SSLParameters parameters = new SSLParameters();
        parameters.setProtocols(new String[] {"TLSv1.3"}); // AK013
        parameters.setCipherSuites(new String[] {"TLS_AES_256_GCM_SHA384"}); // AK014
        parameters.setNamedGroups(new String[] {"X25519MLKEM768", "x25519"}); // AK015
        return parameters;
    }
}
