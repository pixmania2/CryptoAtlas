package io.cryptoatlas.fix;

import io.cryptoatlas.collector.git.Command;
import io.cryptoatlas.collector.git.Git;
import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Makes the temporary copy of a project and turns a tested change into a branch. The folder that the person works in is
 * only read. A new branch is added next to the others; nothing is checked out, merged or pushed.
 */
public final class Repository {

    private static final Set<String> NOT_COPIED = Set.of("target", "node_modules", ".gradle", "atlas-out");

    /**
     * @param project folder of the project inside the copy
     * @param prefix  path of the project inside its repository; empty when it is the repository
     * @param commit  what was copied; null when the folder has no Git history
     * @param tree    identity of the copied content
     * @param edited  files with changes that are not committed, relative to the repository
     */
    record Copy(Path root, Path project, String prefix, String commit, String tree, List<String> edited) {
    }

    private Repository() {
    }

    static Copy copy(Path folder, Path target) throws IOException, InterruptedException {
        Path source = folder.toRealPath();
        Command.Result top = Git.run(source, "rev-parse", "--show-toplevel", "--show-prefix", "HEAD");
        if (!top.ok()) {
            Path project = Files.createDirectories(target);
            copyFiles(source, project);
            Git.must(Git.run(project, "init", "-q"));
            Git.must(Git.run(project, "add", "-A", "-f"));
            Git.must(commit(project, "Crypto Atlas", "atlas@localhost", "Copy"));
            return new Copy(project, project, "", null, tree(project), List.of());
        }
        List<String> lines = top.output().lines().toList();
        String prefix = lines.size() == 3 ? lines.get(1).replaceFirst("/$", "") : "";
        String commit = lines.getLast();
        List<String> edited = Git.run(source, "status", "--porcelain", "--untracked-files=no", "--no-renames").output().lines()
                .filter(l -> l.length() > 3).map(l -> l.substring(3)).toList();
        Git.copy(Path.of(lines.getFirst()), target, commit);
        return new Copy(target, prefix.isEmpty() ? target : target.resolve(prefix), prefix, commit, tree(target), edited);
    }

    private static String tree(Path root) throws IOException, InterruptedException {
        return Git.must(Git.run(root, "rev-parse", "HEAD^{tree}")).strip();
    }

    /** The difference that the change makes, in Git's format. */
    static String diff(Copy copy, Iterable<String> files) throws IOException, InterruptedException {
        List<String> add = new ArrayList<>(List.of("add", "-f", "--"));
        files.forEach(add::add);
        Git.must(Git.run(copy.project, add.toArray(String[]::new)));
        return Git.must(Git.run(copy.project, "diff", "--cached", "--no-color", "--no-ext-diff", "--no-textconv", "--no-renames"));
    }

    /**
     * Adds a branch with one commit, in the name of the person whose repository it is.
     *
     * @param workspace an empty folder for the temporary copy
     * @return name of the new branch
     * @throws IOException with a text for the person when it cannot be done
     */
    public static String createBranch(Path folder, FixReport report, Path workspace) throws IOException, InterruptedException {
        if (report.commit() == null) {
            throw new IOException("The folder has no Git history, so there is nothing to add a branch to. Use the diff instead.");
        }
        Path source = folder.toRealPath();
        String name = Git.run(source, "config", "user.name").output().strip();
        String email = Git.run(source, "config", "user.email").output().strip();
        if (name.isEmpty() || email.isEmpty()) {
            throw new IOException("Git does not know your name yet. Set user.name and user.email first.");
        }
        List<String> top = Git.must(Git.run(source, "rev-parse", "--show-toplevel", "--show-prefix")).lines().toList();
        Path repository = Path.of(top.getFirst());
        Path project = workspace.resolve(top.size() > 1 ? top.get(1) : "").normalize();
        Git.copy(repository, workspace, report.commit());
        Workspace copy = new Workspace(project, List.of());
        for (Map.Entry<String, String> file : report.files().entrySet()) {
            copy.write(file.getKey(), file.getValue());
        }
        diff(new Copy(workspace, project, "", report.commit(), "", List.of()), report.files().keySet());
        Git.must(commit(workspace, name, email, Evidence.commitMessage(report)));
        String wanted = "crypto-atlas/" + report.recipe() + "-" + report.findingId().replace("CA-", "");
        String branch = wanted;
        for (int n = 2; Git.run(repository, "rev-parse", "--verify", "--quiet", "refs/heads/" + branch).ok(); n++) {
            branch = wanted + "-" + n;
        }
        Git.must(Git.run(repository, "fetch", "-q", "--no-tags", "--no-write-fetch-head", "--no-auto-maintenance", workspace.toString(), "HEAD:refs/heads/" + branch));
        return branch;
    }

    private static Command.Result commit(Path root, String name, String email, String message) throws IOException, InterruptedException {
        return Git.run(root, "-c", "user.name=" + name, "-c", "user.email=" + email, "-c", "commit.gpgSign=false", "commit", "-q", "--no-verify", "--allow-empty", "-m", message);
    }

    private static void copyFiles(Path source, Path target) throws IOException {
        Files.walkFileTree(source, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                if (!dir.equals(source) && NOT_COPIED.contains(dir.getFileName().toString()) || dir.equals(target)) {
                    return FileVisitResult.SKIP_SUBTREE;
                }
                Files.createDirectories(target.resolve(source.relativize(dir).toString()));
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                if (attrs.isRegularFile()) { // a link could lead anywhere
                    Files.copy(file, target.resolve(source.relativize(file).toString()));
                }
                return FileVisitResult.CONTINUE;
            }
        });
    }

}
