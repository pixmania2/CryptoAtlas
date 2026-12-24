package io.cryptoatlas.core.model;

import java.util.List;
import java.util.Map;

/**
 * What the scan could and could not see. An empty list of findings means nothing without this.
 *
 * @param filesScanned      source files fully read
 * @param failedFiles       files that could not be parsed
 * @param reducedConfidence files where some library types were missing, so imports were used instead
 * @param notScanned        files this version does not read, counted by extension
 */
public record Coverage(
        int filesScanned,
        List<String> failedFiles,
        List<String> reducedConfidence,
        Map<String, Integer> notScanned) {
}
