package io.cryptoatlas.collector.git;

import io.cryptoatlas.collector.Estate;
import io.cryptoatlas.collector.PolicyFile;
import io.cryptoatlas.core.drift.Comparison;
import io.cryptoatlas.core.drift.Gate;
import io.cryptoatlas.core.drift.Policy;
import io.cryptoatlas.core.drift.Policy.Exemption;
import io.cryptoatlas.core.drift.Revision;
import io.cryptoatlas.core.drift.Use;
import io.cryptoatlas.core.model.ScanResult;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.TreeSet;

/**
 * Checks a change against the policy: what the project looked like where the change began, and what it looks like now.
 *
 * @param from          where the change began
 * @param to            its last commit, or null for the files in the folder
 * @param result        the scan after the change
 * @param newExceptions exceptions that the change itself adds, which a reviewer should see
 * @param notes         what limits the answer
 */
public record ChangeCheck(Revision from, Revision to, Gate gate, Policy policy, ScanResult result, List<Exemption> newExceptions, List<String> notes) {

    /**
     * @param base the branch or commit that the change is meant for
     * @param head the change, or null for the files as they are in the folder
     * @throws IOException with a text for the person when the check is not possible
     */
    public static ChangeCheck run(Path folder, String base, String head, Path mavenRepository, LocalDate today) throws IOException, InterruptedException {
        GitProject project = GitProject.open(folder);
        Revision target = known(project, base);
        Revision change = known(project, head == null ? "HEAD" : head);
        Optional<Revision> common = project.commonBase(target, change);
        if (common.isEmpty()) {
            throw new IOException(base + " and " + (head == null ? "HEAD" : head) + " share no commit" + (project.isShallow() ? " in this copy. " + SHALLOW : "."));
        }
        Revision from = common.get();
        Revision to = head == null ? null : change;
        List<String> notes = new ArrayList<>();

        // The rules come from the base: a change can ask for an exception, which people see, but not loosen its own check.
        String before = project.read(from, Estate.FILE).orElse(null);
        Path file = project.folder().resolve(Estate.FILE);
        String after = to != null ? project.read(to, Estate.FILE).orElse(null) : Files.isRegularFile(file) ? Files.readString(file) : null;
        Policy asked = PolicyFile.parse(after);
        Policy rules;
        try {
            rules = PolicyFile.parse(before);
        } catch (IOException e) {
            notes.add("The policy where this change began could not be read, so the one of the change was used. " + e.getMessage());
            rules = asked;
            before = after;
        }
        if (!asked.block().equals(rules.block()) || !asked.allow().equals(rules.allow())) {
            notes.add("This change edits the policy. The new policy counts once it is merged");
        }
        List<Exemption> old = rules.exceptions();
        List<Exemption> added = asked.exceptions().stream().filter(e -> !old.contains(e)).toList();
        Policy policy = rules.withExceptions(asked.exceptions());

        try (PastScans scans = new PastScans(project, mavenRepository, null)) {
            ScanResult first = scans.scan(from, before);
            ScanResult second = to == null ? scans.scanFolder(before) : scans.scan(to, before);
            List<Use> now = Use.of(second);
            Comparison comparison = Comparison.between(Use.of(first), now, project.renames(from, to));
            if (to != null) {
                comparison = project.carriedOver(comparison, from, to);
            }
            Gate gate = Gate.check(comparison, now, policy, today);
            TreeSet<String> unread = new TreeSet<>(second.coverage().failedFiles());
            unread.removeAll(first.coverage().failedFiles());
            if (!unread.isEmpty()) {
                notes.add("Could not read " + String.join(", ", unread) + ", so new cryptography there would be missed");
            }
            return new ChangeCheck(from, to, gate, policy, second, added, notes);
        }
    }

    private static final String SHALLOW = "It has only the newest commits. Fetch all of them, with fetch-depth: 0 in actions/checkout or git fetch --unshallow.";

    private static Revision known(GitProject project, String name) throws IOException, InterruptedException {
        Optional<Revision> found = project.find(name);
        if (found.isEmpty()) {
            throw new IOException("There is no branch, tag or commit named " + name + (project.isShallow() ? " in this copy. " + SHALLOW : "."));
        }
        return found.get();
    }
}
