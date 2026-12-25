package io.cryptoatlas.core.model;

import java.util.List;
import java.util.Map;

/**
 * What the scan could and could not see. An empty list of findings means nothing without this.
 *
 * @param filesScanned      source files fully read
 * @param failedFiles       files that could not be parsed
 * @param reducedConfidence files where some library types were missing, so imports were used instead, or where part of the text could not be parsed
 * @param notScanned        files this version does not read, counted by extension
 * @param classesScanned    compiled classes read
 * @param libraries         cryptography found inside each library
 * @param notes             other blind spots, one sentence each
 */
public record Coverage(
        int filesScanned,
        List<String> failedFiles,
        List<String> reducedConfidence,
        Map<String, Integer> notScanned,
        int classesScanned,
        List<LibraryUse> libraries,
        List<String> notes) {

    public Coverage(int filesScanned, List<String> failedFiles, List<String> reducedConfidence, Map<String, Integer> notScanned) {
        this(filesScanned, failedFiles, reducedConfidence, notScanned, 0, List.of(), List.of());
    }

    public Coverage with(int classes, List<LibraryUse> used, List<String> blindSpots) {
        return new Coverage(filesScanned, failedFiles, reducedConfidence, notScanned, classes, used, blindSpots);
    }
}
