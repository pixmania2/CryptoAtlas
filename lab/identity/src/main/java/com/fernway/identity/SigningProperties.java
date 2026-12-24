package com.fernway.identity;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "fernway.signing")
public class SigningProperties {

    private String documentAlgorithm;
    private int keySize = 3072;

    public String getDocumentAlgorithm() {
        return documentAlgorithm;
    }

    public void setDocumentAlgorithm(String documentAlgorithm) {
        this.documentAlgorithm = documentAlgorithm;
    }

    public int getKeySize() {
        return keySize;
    }

    public void setKeySize(int keySize) {
        this.keySize = keySize;
    }
}
