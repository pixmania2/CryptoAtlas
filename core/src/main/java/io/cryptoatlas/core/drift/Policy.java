package io.cryptoatlas.core.drift;

import io.cryptoatlas.core.algorithm.Verdict;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * What new code may not use.
 *
 * @param block      verdicts that stop a change
 * @param allow      algorithms that never do, such as {@code RSA-3072} or {@code ECDH-*}
 * @param exceptions single uses that somebody answers for until a given day
 */
public record Policy(Set<Verdict> block, List<String> allow, List<Exemption> exceptions) {

    public static final Policy DEFAULT = new Policy(Set.of(Verdict.WEAK, Verdict.QUANTUM, Verdict.WITHDRAWN), List.of(), List.of());

    /**
     * @param id        a finding, or null for any
     * @param algorithm name or pattern with {@code *}, or null for any
     * @param path      path or pattern with {@code *}, or null for any
     * @param owner     who answers for it
     * @param until     the last day on which it counts
     */
    public record Exemption(String id, String algorithm, String path, String owner, String reason, LocalDate until) {

        public boolean covers(Use use) {
            return (id == null || id.equals(use.id())) && (algorithm == null || matches(algorithm, use.algorithm()))
                    && (path == null || matches(path, use.path()));
        }

        public boolean expired(LocalDate today) {
            return today.isAfter(until);
        }

        /** What it is for, in a few words. */
        public String subject() {
            String what = algorithm != null ? algorithm : id != null ? id : "Everything";
            return path == null ? what : what + " in " + path;
        }
    }

    public Policy withExceptions(List<Exemption> all) {
        return new Policy(block, allow, all);
    }

    public boolean blocks(Use use) {
        return block.contains(use.verdict()) && allow.stream().noneMatch(a -> matches(a, use.algorithm()));
    }

    /** {@code *} stands for any text, folders included. */
    static boolean matches(String pattern, String text) {
        String regex = List.of(pattern.split("\\*+", -1)).stream().map(Pattern::quote).reduce((a, b) -> a + ".*" + b).orElseThrow();
        return Pattern.compile(regex, Pattern.CASE_INSENSITIVE | Pattern.DOTALL).matcher(text).matches();
    }
}
