package io.cryptoatlas.collector.git;

import io.cryptoatlas.collector.Estate;
import io.cryptoatlas.collector.ProjectScan;
import io.cryptoatlas.core.Product;
import io.cryptoatlas.core.drift.Revision;
import io.cryptoatlas.core.model.ScanResult;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Map;

/**
 * Scans commits of a project in a temporary folder. The project folder, its branches and its index are never touched.
 * Only source code and settings are read, because old commits are not built.
 */
public final class PastScans implements AutoCloseable {

    private final GitProject project;
    private final Path mavenRepository;
    private final Path temporary;
    private final Path files;

    /** @param parent where the temporary folder is made, or null for the computer's usual place */
    public PastScans(GitProject project, Path mavenRepository, Path parent) throws IOException {
        this.project = project;
        this.mavenRepository = mavenRepository;
        this.temporary = (parent == null ? Files.createTempDirectory("crypto-atlas") : Files.createTempDirectory(Files.createDirectories(parent), "past")).toRealPath();
        this.files = Files.createDirectory(temporary.resolve("files"));
    }

    /**
     * @param estate the {@code atlas.yaml} to scan with in place of the commit's own, or null for none. One file for
     *               both sides keeps them comparable, and a change cannot hide its own code.
     */
    public ScanResult scan(Revision at, String estate) throws IOException, InterruptedException {
        // An index of its own lets Git write the files of any commit here, and only those that differ from the last one.
        Map<String, String> index = Map.of("GIT_INDEX_FILE", temporary.resolve("index").toString());
        Git.must(Git.run(project.repository(), index, "--work-tree=" + files, "read-tree", "--reset", "-u", at.hash()));
        return scan(files, estate);
    }

    /** Scans the files as they are in the project folder now, without those that Git ignores. */
    public ScanResult scanFolder(String estate) throws IOException, InterruptedException {
        Path copy = Files.createDirectory(temporary.resolve("now"));
        String names = Git.must(Git.run(project.folder(), "ls-files", "-z", "--cached", "--others", "--exclude-standard", "--full-name"));
        for (String name : names.split("\0")) {
            Path file = project.repository().resolve(name);
            if (!name.isEmpty() && Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
                Path target = copy.resolve(name);
                Files.createDirectories(target.getParent());
                Files.copy(file, target, StandardCopyOption.REPLACE_EXISTING);
            }
        }
        return scan(copy, estate);
    }

    private ScanResult scan(Path root, String estate) throws IOException {
        Path folder = Files.createDirectories(root.resolve(project.prefix())); // an old commit may not have it yet
        if (!folder.toRealPath().equals(folder)) {
            throw new IOException(project.prefix() + " is a link in one of the commits, so it was not scanned.");
        }
        Path file = folder.resolve(Estate.FILE);
        Files.deleteIfExists(file);
        if (estate != null) {
            Files.writeString(file, estate);
        }
        ProjectScan.Options options = new ProjectScan.Options(List.of(), mavenRepository, false, List.of(), false);
        return new ProjectScan(options, text -> { }).run(folder, Product.VERSION);
    }

    @Override
    public void close() throws IOException {
        Git.delete(temporary);
    }
}
