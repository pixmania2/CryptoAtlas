package com.fernway.identity;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.Signature;

@Service
public class DocumentSigner {

    private final SigningProperties properties;
    private final Environment environment;

    @Value("${fernway.archive.digest}")
    private String archiveDigest;

    @Value("${fernway.receipt.digest:SHA-1}")
    private String receiptDigest;

    public DocumentSigner(SigningProperties properties, Environment environment) {
        this.properties = properties;
        this.environment = environment;
    }

    public Signature signature() throws GeneralSecurityException {
        return Signature.getInstance(properties.getDocumentAlgorithm()); // AK041
    }

    public MessageDigest archive() throws GeneralSecurityException {
        return MessageDigest.getInstance(archiveDigest); // AK042
    }

    public MessageDigest receipt() throws GeneralSecurityException {
        return MessageDigest.getInstance(receiptDigest); // AK043
    }

    public MessageDigest audit() throws GeneralSecurityException {
        return MessageDigest.getInstance(environment.getProperty("fernway.audit.digest")); // AK044
    }
}
