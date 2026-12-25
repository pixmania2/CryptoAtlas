package io.cryptoatlas.fix;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What a recipe wants to change, and what has to be shown before anyone may rely on it.
 *
 * @param summary one sentence about the change
 * @param files   new text of each changed or added file, by its path in the project
 * @param adds    name of the algorithm that must appear where the old one was, when the old one stays as a fallback;
 *                null when the old one must be gone
 * @param kept    old algorithms that stay on purpose
 * @param checks  programs that test the cryptography
 * @param caveats what no test in a sandbox can show
 */
record Change(String summary, Map<String, String> files, String adds, List<Kept> kept, List<CryptoCheck> checks, List<String> caveats) {

    Change {
        files = Collections.unmodifiableMap(new LinkedHashMap<>(files));
        kept = List.copyOf(kept);
        checks = List.copyOf(checks);
        caveats = List.copyOf(caveats);
    }

    /** @param algorithm display name, as in a finding */
    record Kept(String path, String algorithm, String reason) {
    }

    /**
     * @param where   which container runs it
     * @param program file under {@code checks}
     * @param module  folder of the Maven module whose classes it needs; null when it needs none
     * @param files   extra files for it, by name
     */
    record CryptoCheck(Where where, String program, String module, List<String> arguments, Map<String, String> files) {
    }

    enum Where {
        /** The Java version of the project, with its compiled classes. */
        PROJECT,
        /** The newest Java, which has the hybrid key exchange. */
        NEW_JAVA,
        /** Linux with nginx, OpenSSH and OpenSSL. */
        SERVERS
    }
}
