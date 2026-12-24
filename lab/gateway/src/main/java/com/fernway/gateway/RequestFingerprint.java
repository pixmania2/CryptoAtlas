package com.fernway.gateway;

import com.fernway.kit.Digests;
import com.google.common.hash.Hashing;
import org.apache.commons.codec.digest.DigestUtils;

import java.nio.charset.StandardCharsets;

public class RequestFingerprint {

    public String of(String body) {
        return Digests.standard(body.getBytes(StandardCharsets.UTF_8));
    }

    public String cacheKey(String url) {
        return DigestUtils.md5Hex(url); // AK023
    }

    public String shard(String merchant) {
        return Hashing.sha1().hashString(merchant, StandardCharsets.UTF_8).toString(); // AK024
    }

    /** Text about algorithms is not a use of one. */
    public String help() {
        return "Send an RSA or HmacSHA256 signature. MessageDigest.getInstance(\"MD5\") is no longer accepted.";
    }
}
