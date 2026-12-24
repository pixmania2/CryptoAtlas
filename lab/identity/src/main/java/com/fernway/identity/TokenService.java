package com.fernway.identity;

import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import com.nimbusds.jose.JWEAlgorithm;
import com.nimbusds.jose.EncryptionMethod;
import com.nimbusds.jose.JWEHeader;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import io.jsonwebtoken.Jwts;

import java.security.PrivateKey;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;

public class TokenService {

    public String session(PrivateKey key, String user) {
        return Jwts.builder().subject(user).signWith(key, Jwts.SIG.ES256).compact(); // AK030
    }

    public String partner(RSAPublicKey pub, RSAPrivateKey key, String partner) {
        return JWT.create().withSubject(partner).sign(Algorithm.RSA256(pub, key)); // AK031
    }

    public String internal(String secret) {
        return JWT.create().sign(Algorithm.HMAC256(secret)); // AK032
    }

    public JWSHeader header() {
        return new JWSHeader(JWSAlgorithm.PS256); // AK033
    }

    public JWEHeader encrypted() {
        return new JWEHeader(
                JWEAlgorithm.RSA_OAEP_256, // AK034
                EncryptionMethod.A256GCM); // AK035
    }

    public boolean accepts(JWSHeader header) {
        return header.getAlgorithm() == JWSAlgorithm.RS512;
    }
}
