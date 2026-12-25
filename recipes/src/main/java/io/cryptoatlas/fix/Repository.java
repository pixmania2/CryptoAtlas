package io.cryptoatlas.fix;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Makes the temporary copy of a project and turns a tested change into a branch. The folder that the person works in is
 * only read. A new branch is added next to the others; nothing is checked out, merged or pushed.
 */
public final class Repository {

    private static final Map<String, String> QUIET = Map.of("GIT_TERMINAL_PROMPT", "0", "GIT_LFS_SKIP_SMUDGE", "1", "GIT_OPTIONAL_LOCKS", "0", "LC_ALL", "C");
    private static final Set<String> NOT_COPIED = Set.of("target", "node_modules", ".gradle", "atlas-out");
    private static final Duration LIMIT = Duration.ofMinutes(10);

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
        Command.Result top = git(source, "rev-parse", "--show-toplevel", "--show-prefix", "HEAD");
        if (!top.ok()) {
            Path project = Files.createDirectories(target);
            copyFiles(source, project);
            must(git(project, "init", "-q"));
            must(git(project, "add", "-A", "-f"));
            must(commit(project, "Crypto Atlas", "atlas@localhost", "Copy"));
            return new Copy(project, project, "", null, tree(project), List.of());
        }
        List<String> lines = top.output().lines().toList();
        String prefix = lines.size() == 3 ? lines.get(1).replaceFirst("/$", "") : "";
        String commit = lines.getLast();
        List<String> edited = git(source, "status", "--porcelain", "--untracked-files=no", "--no-renames").output().lines()
                .filter(l -> l.length() > 3).map(l -> l.substring(3)).toList();
        clone(Path.of(lines.getFirst()), target, commit);
        return new Copy(target, prefix.isEmpty() ? target : target.resolve(prefix), prefix, commit, tree(target), edited);
    }

    private static void clone(Path repository, Path target, String commit) throws IOException, InterruptedException {
        // Without --local, Git copies its files when it cannot link them, as between two drives.
        must(git(repository, "clone", "-q", "--no-checkout", "--no-tags", repository.toString(), target.toString()));
        must(git(target, "checkout", "-q", "--detach", commit));
    }

    private static String tree(Path root) throws IOException, InterruptedException {
        return must(git(root, "rev-parse", "HEAD^{tree}")).strip();
    }

    /** The difference that the change makes, in Git's format. */
    static String diff(Copy copy, Iterable<String> files) throws IOException, InterruptedException {
        List<String> add = new ArrayList<>(List.of("add", "-f", "--"));
        files.forEach(add::add);
        must(git(copy.project, add.toArray(String[]::new)));
        return must(git(copy.project, "diff", "--cached", "--no-color", "--no-ext-diff", "--no-textconv", "--no-renames"));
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
        String name = git(source, "config", "user.name").output().strip();
        String email = git(source, "config", "user.email").output().strip();
        if (name.isEmpty() || email.isEmpty()) {
            throw new IOException("Git does not know your name yet. Set user.name and user.email first.");
        }
        List<String> top = must(git(source, "rev-parse", "--show-toplevel", "--show-prefix")).lines().toList();
        Path repository = Path.of(top.getFirst());
        Path project = workspace.resolve(top.size() > 1 ? top.get(1) : "").normalize();
        clone(repository, workspace, report.commit());
        Workspace copy = new Workspace(project, List.of());
        for (Map.Entry<String, String> file : report.files().entrySet()) {
            copy.write(file.getKey(), file.getValue());
        }
        diff(new Copy(workspace, project, "", report.commit(), "", List.of()), report.files().keySet());
        must(commit(workspace, name, email, Evidence.commitMessage(report)));
        String wanted = "crypto-atlas/" + report.recipe() + "-" + report.findingId().replace("CA-", "");
        String branch = wanted;
        for (int n = 2; git(repository, "rev-parse", "--verify", "--quiet", "refs/heads/" + branch).ok(); n++) {
            branch = wanted + "-" + n;
        }
        must(git(repository, "fetch", "-q", "--no-tags", "--no-write-fetch-head", "--no-auto-maintenance", workspace.toString(), "HEAD:refs/heads/" + branch));
        return branch;
    }

    private static Command.Result commit(Path root, String name, String email, String message) throws IOException, InterruptedException {
        return git(root, "-c", "user.name=" + name, "-c", "user.email=" + email, "-c", "commit.gpgSign=false", "commit", "-q", "--no-verify", "--allow-empty", "-m", message);
    }

    private static Command.Result git(Path folder, String... arguments) throws IOException, InterruptedException {
        // Hooks and helpers are programs that a repository can name, and none of them may run here.
        List<String> command = new ArrayList<>(List.of("git", "-c", "core.hooksPath=/dev/null", "-c", "core.fsmonitor=false",
                "-c", "core.longpaths=true", "-c", "core.quotePath=false", "-C", folder.toString()));
        if (!arguments[0].equals("status")) { // the person's own line breaks decide whether their files count as changed
            command.addAll(List.of("-c", "core.autocrlf=false"));
        }
        command.addAll(List.of(arguments));
        try {
            return Command.run(command, null, QUIET, LIMIT);
        } catch (IOException e) {
            throw new IOException("Git could not be started. Install it, or add it to the path.", e);
        }
    }

    private static String must(Command.Result result) throws IOException {
        if (!result.ok()) {
            throw new IOException("Git said: " + result.tail(5));
        }
        return result.output();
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

    /** Deletes a temporary copy. Git makes some of its files read-only, which Windows takes seriously. */
    public static void delete(Path folder) throws IOException {
        if (!Files.exists(folder, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        Files.walkFileTree(folder, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                if (!attrs.isSymbolicLink()) {
                    file.toFile().setWritable(true);
                }
                Files.delete(file);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path dir, IOException e) throws IOException {
                Files.delete(dir);
                return FileVisitResult.CONTINUE;
            }
        });
    }
}
