package io.cryptoatlas.server;

import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.MalformedInputException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * Shows a few lines around a finding, read from the project's folder when someone looks. Source code is never stored.
 * Only Java files are shown, because settings files can hold passwords next to the line of interest.
 */
@Component
class SourceViewer {

    private static final int AROUND = 6;

    /** @param changed whether the file was saved after the scan, so that the line may have moved */
    record Excerpt(int firstLine, List<String> lines, boolean changed) {
    }

    Excerpt around(String folder, String path, int line, OffsetDateTime scanned) {
        if (line < 1 || !path.endsWith(".java") || path.contains("!/")) {
            return null;
        }
        try {
            Path root = Path.of(folder).toRealPath();
            Path file = root.resolve(path).toRealPath();
            if (!file.startsWith(root)) {
                return null;
            }
            List<String> all = Files.readAllLines(file);
            if (line > all.size()) {
                return null;
            }
            int from = Math.max(0, line - 1 - AROUND);
            boolean changed = Files.getLastModifiedTime(file).toInstant().isAfter(scanned.toInstant());
            return new Excerpt(from + 1, all.subList(from, Math.min(all.size(), line + AROUND)), changed);
        } catch (MalformedInputException e) {
            return null; // not UTF-8
        } catch (IOException e) {
            return null; // moved or deleted since the scan
        }
    }
}
