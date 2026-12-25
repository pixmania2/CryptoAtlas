package io.cryptoatlas.server;

import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Shows a few lines around a finding, read from the project's folder when someone looks. Source code is never stored.
 * Only code is shown, because settings files can hold passwords next to the line of interest. JavaScript and Python
 * projects often keep their settings in code, so files with such a name are left out too.
 */
@Component
class SourceViewer {

    private static final int AROUND = 6;
    private static final Pattern CODE = Pattern.compile("(?i).*\\.(java|[cm]?[jt]s|[jt]sx|py|vue|svelte)");
    private static final Pattern SETTINGS = Pattern.compile("(?i)(.*/)?[^/]*(settings?|config|secrets?|credentials?|constants|env)[^/]*\\.([cm]?[jt]s|py)");

    /** @param changed whether the file was saved after the scan, so that the line may have moved */
    record Excerpt(int firstLine, List<String> lines, boolean changed) {
    }

    /** @return the whole file with \n at the end of each line, or null when it is not code, may hold secrets, or cannot be read */
    String whole(String folder, String path) {
        List<String> all = lines(folder, path);
        return all == null ? null : String.join("\n", all) + "\n";
    }

    Excerpt around(String folder, String path, int line, OffsetDateTime scanned) {
        List<String> all = line < 1 ? null : lines(folder, path);
        if (all == null || line > all.size()) {
            return null;
        }
        try {
            boolean changed = Files.getLastModifiedTime(Path.of(folder, path)).toInstant().isAfter(scanned.toInstant());
            int from = Math.max(0, line - 1 - AROUND);
            return new Excerpt(from + 1, all.subList(from, Math.min(all.size(), line + AROUND)), changed);
        } catch (IOException e) {
            return null; // deleted just now
        }
    }

    /** Code of the project itself, in a file that by its name holds no settings or secrets. */
    static boolean isCode(String path) {
        return CODE.matcher(path).matches() && !SETTINGS.matcher(path).matches() && !path.contains("!/");
    }

    private static List<String> lines(String folder, String path) {
        if (!isCode(path)) {
            return null;
        }
        try {
            Path root = Path.of(folder).toRealPath();
            Path file = root.resolve(path).toRealPath();
            return file.startsWith(root) ? Files.readAllLines(file) : null;
        } catch (IOException e) {
            return null; // moved or deleted since the scan, or not UTF-8
        }
    }
}
