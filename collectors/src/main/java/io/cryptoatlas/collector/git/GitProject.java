package io.cryptoatlas.collector.git;

import io.cryptoatlas.core.drift.Comparison;
import io.cryptoatlas.core.drift.Revision;
import io.cryptoatlas.core.drift.Use;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * A project folder inside a Git repository, and questions about its commits.
 *
 * @param prefix path of the project inside its repository; empty when it is the repository
 */
public record GitProject(Path repository, String prefix) {

    private static final String FORMAT = "--format=%H%x09%ct%x09%s";

    /** @throws IOException with a text for the person when the folder has no commits */
    public static GitProject open(Path folder) throws IOException, InterruptedException {
        Command.Result top = Git.run(folder.toRealPath(), "rev-parse", "--show-toplevel", "--show-prefix");
        if (!top.ok()) {
            throw new IOException(folder + " is not part of a Git repository. Git said: " + top.tail(1));
        }
        List<String> lines = top.output().lines().toList();
        GitProject project = new GitProject(Path.of(lines.getFirst()), lines.size() > 1 ? lines.get(1).replaceFirst("/$", "") : "");
        if (project.find("HEAD").isEmpty()) {
            throw new IOException(folder + " has no commits yet.");
        }
        return project;
    }

    public Path folder() {
        return repository.resolve(prefix);
    }

    String ask(String... question) throws IOException, InterruptedException {
        List<String> command = new ArrayList<>(List.of("rev-parse"));
        command.addAll(List.of(question));
        return Git.must(Git.run(repository, command.toArray(String[]::new))).strip();
    }

    /** The commit that a branch, tag or hash stands for. */
    public Optional<Revision> find(String name) throws IOException, InterruptedException {
        if (name.startsWith("-")) {
            return Optional.empty();
        }
        Command.Result hash = Git.run(repository, "rev-parse", "--verify", "--quiet", "--end-of-options", name + "^{commit}");
        return hash.ok() ? Optional.of(describe(hash.output().strip())) : Optional.empty();
    }

    private Revision describe(String hash) throws IOException, InterruptedException {
        return revision(Git.must(Git.run(repository, "log", "-1", FORMAT, hash)).strip(), Map.of());
    }

    /** The commit where the two lines of work parted, or empty when they share none that is known here. */
    public Optional<Revision> commonBase(Revision a, Revision b) throws IOException, InterruptedException {
        Command.Result base = Git.run(repository, "merge-base", a.hash(), b.hash());
        return base.ok() ? Optional.of(describe(base.output().strip())) : Optional.empty();
    }

    /** Whether old commits were left out when the repository was fetched. */
    public boolean isShallow() throws IOException, InterruptedException {
        return Git.run(repository, "rev-parse", "--is-shallow-repository").output().strip().equals("true");
    }

    /** The commits that changed the project, oldest first. A merged branch counts as one step. */
    public List<Revision> history(Revision end) throws IOException, InterruptedException {
        Map<String, String> tags = tags(end);
        List<Revision> all = new ArrayList<>(Git.must(Git.run(repository, "log", "--first-parent", FORMAT, end.hash(), "--", path(""))).lines()
                .map(l -> revision(l, tags)).toList());
        return all.reversed();
    }

    /** The tagged commits that lead to this one, oldest first. */
    public List<Revision> releases(Revision end) throws IOException, InterruptedException {
        List<Revision> all = new ArrayList<>();
        for (Map.Entry<String, String> tag : tags(end).entrySet()) {
            Revision r = describe(tag.getKey());
            all.add(new Revision(r.hash(), r.at(), tag.getValue(), r.subject()));
        }
        all.sort(Comparator.comparing(Revision::at));
        return all;
    }

    private Map<String, String> tags(Revision end) throws IOException, InterruptedException {
        Map<String, String> tags = new LinkedHashMap<>();
        // The second field is the commit of a tag that has a message of its own; the first is that of a plain one.
        Git.must(Git.run(repository, "for-each-ref", "refs/tags", "--merged=" + end.hash(), "--sort=creatordate",
                "--format=%(objectname)%09%(*objectname)%09%(refname:short)")).lines().map(l -> l.split("\t", 3)).filter(p -> p.length == 3)
                .forEach(p -> tags.put(p[1].isEmpty() ? p[0] : p[1], p[2]));
        return tags;
    }

    private static Revision revision(String line, Map<String, String> tags) {
        String[] parts = line.split("\t", 3);
        return new Revision(parts[0], Instant.ofEpochSecond(Long.parseLong(parts[1])), tags.get(parts[0]), parts.length > 2 ? parts[2] : "");
    }

    /**
     * New paths of the files that were renamed since a commit, by their old path, relative to the project.
     *
     * @param to the later commit, or null for the files as they are in the folder now
     */
    public Map<String, String> renames(Revision from, Revision to) throws IOException, InterruptedException {
        List<String> command = new ArrayList<>(List.of("diff", "--name-status", "--no-ext-diff", "--no-textconv", "--diff-filter=R", "-M", from.hash()));
        if (to != null) {
            command.add(to.hash());
        }
        command.addAll(List.of("--", path("")));
        Map<String, String> renamed = new LinkedHashMap<>();
        Git.must(Git.run(repository, command.toArray(String[]::new))).lines()
                .map(l -> l.split("\t")).filter(p -> p.length == 3).forEach(p -> renamed.put(inside(p[1]), inside(p[2])));
        return renamed;
    }

    /** A file as it was in a commit, or empty when it did not exist. */
    public Optional<String> read(Revision at, String file) throws IOException, InterruptedException {
        String name = at.hash() + ":" + path(file);
        return Git.run(repository, "cat-file", "-e", name).ok() ? Optional.of(Git.must(Git.run(repository, "cat-file", "blob", name))) : Optional.empty();
    }

    /**
     * The commits that last changed some lines of a file, as seen from {@code at}. Changes of white space, and lines
     * that moved within the file, do not count. Line 0 stands for the whole file, such as a key store.
     */
    public Map<Integer, Revision> authors(Revision at, String file, Collection<Integer> lines) throws IOException, InterruptedException {
        return authors(at, file, lines, List.of("-M"));
    }

    private Map<Integer, Revision> authors(Revision at, String file, Collection<Integer> lines, List<String> moves) throws IOException, InterruptedException {
        Map<Integer, Revision> authors = new HashMap<>();
        if (lines.contains(0)) {
            String last = Git.run(repository, "log", "-1", FORMAT, at.hash(), "--", path(file)).output().strip();
            if (!last.isEmpty()) {
                authors.put(0, revision(last, Map.of()));
            }
        }
        List<String> command = new ArrayList<>(List.of("blame", "-w", "--no-textconv", "--porcelain"));
        command.addAll(moves);
        int options = command.size();
        lines.stream().distinct().filter(l -> l > 0).forEach(l -> command.addAll(List.of("-L", l + "," + l)));
        if (command.size() == options) {
            return authors;
        }
        command.addAll(List.of(at.hash(), "--", path(file)));
        Command.Result blame = Git.run(repository, command.toArray(String[]::new));
        if (!blame.ok()) {
            return authors; // a finding can be in a file that is made up, such as an entry of a jar
        }
        // Git describes a commit only the first time it names it.
        Map<Integer, String> hashes = new LinkedHashMap<>();
        Map<String, Instant> times = new HashMap<>();
        Map<String, String> subjects = new HashMap<>();
        String hash = null;
        for (String line : blame.output().lines().toList()) {
            if (line.startsWith("\t")) {
                hash = null;
            } else if (hash == null) {
                String[] parts = line.split(" ");
                hash = parts[0];
                hashes.put(Integer.parseInt(parts[2]), hash);
            } else if (line.startsWith("committer-time ")) {
                times.put(hash, Instant.ofEpochSecond(Long.parseLong(line.substring(15))));
            } else if (line.startsWith("summary ")) {
                subjects.put(hash, line.substring(8));
            }
        }
        hashes.forEach((line, h) -> authors.put(line, new Revision(h, times.get(h), null, subjects.getOrDefault(h, ""))));
        return authors;
    }

    /**
     * Finds uses that look new but whose line was carried over from another file. The use has to be gone from its old
     * place, because a copy is new, and Git has to trace the line to a commit from before the change.
     */
    Comparison carriedOver(Comparison c, Revision from, Revision to) throws IOException, InterruptedException {
        List<Use> gone = new ArrayList<>(c.removed());
        List<Comparison.Move> found = new ArrayList<>();
        for (Use use : c.added()) {
            Optional<Use> old = gone.stream().filter(u -> u.algorithm().equals(use.algorithm()) && u.api().equals(use.api())).findFirst();
            if (old.isPresent() && use.line() > 0) {
                Revision by = authors(to, use.path(), List.of(use.line()), List.of("-C20", "-C")).get(use.line());
                if (by != null && Git.run(repository, "merge-base", "--is-ancestor", by.hash(), from.hash()).ok()) {
                    gone.remove(old.get());
                    found.add(new Comparison.Move(old.get(), use));
                }
            }
        }
        return c.withMoves(found);
    }

    /** Whether a commit came after {@code old} on the way to {@code end}. */
    public boolean isBetween(Revision commit, Revision old, Revision end) throws IOException, InterruptedException {
        return !Git.run(repository, "merge-base", "--is-ancestor", commit.hash(), old.hash()).ok()
                && Git.run(repository, "merge-base", "--is-ancestor", commit.hash(), end.hash()).ok();
    }

    private String path(String file) {
        return prefix.isEmpty() ? file.isEmpty() ? "." : file : file.isEmpty() ? prefix : prefix + "/" + file;
    }

    private String inside(String path) {
        return !prefix.isEmpty() && path.startsWith(prefix + "/") ? path.substring(prefix.length() + 1) : path;
    }
}
