package io.cryptoatlas.fix;

import io.cryptoatlas.core.model.Finding;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.List;

/**
 * The temporary copy that recipes read and change.
 *
 * @param findings what a scan of this copy found
 */
record Workspace(Path root, List<Finding> findings) {

    String read(String path) throws NotAutomatic {
        Path file = resolve(path);
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
            throw new NotAutomatic(path + " is not a file that can be changed.");
        }
        try {
            return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(Files.readAllBytes(file))).toString();
        } catch (CharacterCodingException e) {
            throw new NotAutomatic(path + " is not UTF-8 text, so changing it could damage it.");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    boolean exists(String path) {
        return Files.exists(resolve(path), LinkOption.NOFOLLOW_LINKS);
    }

    void write(String path, String text) throws IOException {
        Path file = resolve(path);
        Path real = root.toRealPath();
        if (!file.getParent().toRealPath().startsWith(real) || Files.isSymbolicLink(file)) {
            throw new IOException(path + " leads out of the project");
        }
        Files.writeString(file, text);
    }

    /** Folder of the Maven module that a file belongs to, relative to the project; empty for the project itself, null for none. */
    String module(String path) {
        for (Path dir = resolve(path).getParent(); dir != null && dir.startsWith(root); dir = dir.getParent()) {
            if (Files.exists(dir.resolve("pom.xml"))) {
                return root.relativize(dir).toString().replace('\\', '/');
            }
        }
        return null;
    }

    private Path resolve(String path) {
        Path file = root.resolve(path).normalize();
        if (!file.startsWith(root)) {
            throw new IllegalArgumentException(path + " leads out of the project");
        }
        return file;
    }
}
