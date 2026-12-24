package io.cryptoatlas.core.model;

import io.cryptoatlas.core.algorithm.Algorithm;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.Comparator;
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
 * @param proof          everything that supports the finding, weakest first; {@code evidence} is the strongest of them
 * @param reachable      whether the application can reach this code; null when no compiled code was read
 * @param seenRunning    whether a recording shows this call; null when no recording could show it. False means
 *                       "not seen", never "unused"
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
        List<Step> trail,
        List<Evidence> proof,
        Boolean reachable,
        Boolean seenRunning) {

    /** A finding by one collector, before it is joined with the others. */
    public Finding(String id, String ruleId, String api, Algorithm algorithm, String rawValue, Resolution resolution,
                   EvidenceLevel evidence, CodeContext context, Location location, boolean typeConfidence, List<Step> trail) {
        this(id, ruleId, api, algorithm, rawValue, resolution, evidence, context, location, typeConfidence, trail,
                List.of(), null, null);
    }

    public Finding withProof(List<Evidence> all) {
        List<Evidence> sorted = all.stream().distinct().sorted(Comparator.comparing(Evidence::level)).toList();
        return new Finding(id, ruleId, api, algorithm, rawValue, resolution, sorted.getLast().level(), context, location,
                typeConfidence, trail, sorted, reachable, seenRunning);
    }

    /** The fingerprint of the public key this finding is about, or null. */
    public String publicKey() {
        return proof.stream().map(Evidence::publicKey).filter(java.util.Objects::nonNull).findFirst().orElse(null);
    }

    /** The last day of the certificate this finding is about, or null. */
    public LocalDate validUntil() {
        return proof.stream().map(Evidence::validUntil).filter(java.util.Objects::nonNull).max(Comparator.naturalOrder()).orElse(null);
    }

    public Finding withReachable(Boolean value) {
        return new Finding(id, ruleId, api, algorithm, rawValue, resolution, evidence, context, location,
                typeConfidence, trail, proof, value, seenRunning);
    }

    public Finding withSeenRunning(Boolean value) {
        return new Finding(id, ruleId, api, algorithm, rawValue, resolution, evidence, context, location,
                typeConfidence, trail, proof, reachable, value);
    }

    public Finding withAlgorithm(String newId, Algorithm value, String raw, Resolution how) {
        return new Finding(newId, ruleId, api, value, raw, how, evidence, context, location,
                typeConfidence, trail, proof, reachable, seenRunning);
    }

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
