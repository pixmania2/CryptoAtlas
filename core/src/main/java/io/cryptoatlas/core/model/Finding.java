package io.cryptoatlas.core.model;

import io.cryptoatlas.core.algorithm.Algorithm;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

/**
 * One use of cryptography at one place. A call that several algorithms can reach gives one finding per algorithm.
 *
 * @param id             stable identity; see {@link #identity}
 * @param ruleId         rule that matched
 * @param api            the library call, such as {@code javax.crypto.Cipher.getInstance}
 * @param rawValue       the name as the code spells it; null when unresolved
 * @param typeConfidence false when the scanner matched on imports because library types were not available
 * @param trail          how the value got here, nearest step first
 */
public record Finding(
        String id,
        String ruleId,
        String api,
        Algorithm algorithm,
        String rawValue,
        Resolution resolution,
        EvidenceLevel evidence,
        CodeContext context,
        Location location,
        boolean typeConfidence,
        List<Step> trail) {

    /**
     * Identity that survives code moving up or down a file: method, API, spelling of the algorithm, and a counter
     * for repeats of the same three. Line numbers are left out on purpose.
     */
    public static String identity(Location location, String api, String rawValue, int repeat) {
        String key = String.join("|", location.path(), location.symbol(), api, String.valueOf(rawValue), String.valueOf(repeat));
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8));
            return "CA-" + HexFormat.of().formatHex(hash, 0, 6);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Every Java platform must provide SHA-256", e);
        }
    }
}
