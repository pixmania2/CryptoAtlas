package io.cryptoatlas.fix;

import io.cryptoatlas.collector.ProjectScan;
import io.cryptoatlas.collector.git.Git;
import io.cryptoatlas.core.Product;
import io.cryptoatlas.core.algorithm.Verdict;
import io.cryptoatlas.core.model.CodeContext;
import io.cryptoatlas.core.model.Finding;
import io.cryptoatlas.core.model.Location;
import io.cryptoatlas.fix.Change.Kept;
import io.cryptoatlas.fix.FixReport.Check;
import io.cryptoatlas.fix.FixReport.Outcome;
import io.cryptoatlas.fix.FixReport.Result;
import io.cryptoatlas.fix.FixReport.Stage;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Takes one finding through six steps: match, patch, build and test, check the cryptography, scan again, deliver. All of
 * it happens on a temporary copy of the last commit. Only a change that passes every step is called tested.
 */
public final class FixLab {

    static final List<String> STAGES = List.of("Match", "Patch", "Build and test", "Check the cryptography", "Scan again", "Deliver");

    /**
     * What can be done about a finding, judged by the finding alone.
     *
     * @param recipe id of the recipe that would be tried; null when there is only a written plan
     */
    public record Offer(String findingId, String recipe, String title) {
    }

    private final FixOptions options;
    private final Consumer<String> progress;
    private final Docker docker;
    private volatile Path work;

    public FixLab(FixOptions options, Consumer<String> progress) {
        this.options = options;
        this.progress = progress;
        this.docker = new Docker(options);
    }

    /** Empty when the finding needs no change. */
    public static Optional<Offer> offer(Finding f) {
        if (!Recipes.needsChange(f) || f.algorithm().verdict() == Verdict.UNKNOWN) {
            return Optional.empty();
        }
        return Optional.of(Recipes.forFinding(f).map(r -> new Offer(f.id(), r.id(), r.title()))
                .orElseGet(() -> new Offer(f.id(), null, WrittenPlan.of(f, null).title())));
    }

    public static WrittenPlan plan(Finding f) {
        return WrittenPlan.of(f, null);
    }

    /** Ends a run that is no longer wanted and removes its container and its copy. */
    public void stop() {
        docker.stop();
        Path copy = work;
        if (copy != null) {
            try {
                Git.delete(copy);
            } catch (IOException e) {
                // clean() removes it next time
            }
        }
    }

    /** Removes what an earlier run left behind when it was stopped from outside. Not for use while another one runs. */
    public void clean() throws IOException, InterruptedException {
        Path copies = options.home().resolve("copies");
        Git.delete(copies);
        try {
            docker.clean();
        } catch (IOException e) {
            // without Docker there are no containers
        }
    }

    /** @throws IOException with a text for the person when nothing could be tried */
    public FixReport run(Path folder, String findingId) throws IOException, InterruptedException {
        return run(folder, findingId, null, true);
    }

    /** Takes a change that a language model wrote through the same steps. It can end as failed or as not proven, but not as passed. */
    public FixReport run(Path folder, String findingId, Draft draft) throws IOException, InterruptedException {
        return run(folder, findingId, draft, true);
    }

    /** Makes the change and shows it, but builds and tests nothing. Needs no containers. */
    public FixReport preview(Path folder, String findingId) throws IOException, InterruptedException {
        return run(folder, findingId, null, false);
    }

    private FixReport run(Path folder, String findingId, Draft draft, boolean test) throws IOException, InterruptedException {
        long clock = System.nanoTime();
        work = Files.createTempDirectory(Files.createDirectories(options.home().resolve("copies")), "fix");
        try {
            return new Run(folder.toRealPath(), work, clock, draft).go(findingId, test);
        } finally {
            Git.delete(work);
        }
    }

    private final class Run {

        private final Path folder;
        private final Path work;
        private final long clock;
        private final Draft draft;
        private final List<Stage> stages = new ArrayList<>();
        private Finding finding;
        private Recipe recipe;
        private Change change;
        private Repository.Copy copy;
        private ProjectBuild build;
        private String diff = "";
        private List<String> solved = List.of();

        Run(Path folder, Path work, long clock, Draft draft) {
            this.folder = folder;
            this.work = work;
            this.clock = clock;
            this.draft = draft;
        }

        FixReport go(String findingId, boolean test) throws IOException, InterruptedException {
            step("copying the last commit");
            copy = Repository.copy(folder, work.resolve("copy"));
            List<Finding> before = scan();
            finding = before.stream().filter(f -> f.id().equals(findingId)).findFirst().orElseThrow(() -> new IOException(
                    copy.commit() == null ? "The source code and settings have no finding " + findingId + ". Scan the project again."
                            : "The last commit has no finding " + findingId + ". Fixes start from the last commit, so commit your changes and scan the project again. "
                            + "Findings that only compiled code or a recording shows cannot be fixed here."));
            Optional<Recipe> found = draft == null ? Recipes.forFinding(finding) : Optional.of(new DraftRecipe(draft));
            if (found.isEmpty()) {
                return report(Result.PLAN, WrittenPlan.of(finding, null));
            }
            recipe = found.get();
            Workspace project = new Workspace(copy.project(), before);
            try {
                change = recipe.change(finding, project);
            } catch (NotAutomatic e) {
                return report(Result.PLAN, WrittenPlan.of(finding, e.getMessage()));
            }
            stages.add(new Stage(STAGES.get(0), Outcome.PASSED, draft == null ? "The recipe " + recipe.id() + " fits this place."
                    : "The draft fits the last commit. No recipe does, so the steps below are all that is known about it.", List.of()));

            step("changing the copy");
            build = new ProjectBuild(docker, options, copy, folder, work);
            if (!test) {
                patch(project);
                stages.add(new Stage(STAGES.get(2), Outcome.NOT_SHOWN, "This is only a preview. Nothing was built or tested.", List.of()));
                return report(Result.INCOMPLETE, null);
            }
            boolean runs = draft == null || build.isMaven() && changes(".java");
            if (runs) {
                docker.check();
            }
            if (runs && build.isMaven()) {
                // The untouched copy goes first, because it is the only one that can say how things were.
                progress.accept("Step 3 of 6: building and testing the project as it is");
                earlier = build.before(change.files().keySet().stream().filter(f -> f.endsWith(".java")).map(project::module).findFirst().orElse(null));
            }
            if (!patch(project) || !(runs ? buildAndCheck() : unbuilt()) || !rescan(before)) {
                return report(stages.stream().anyMatch(s -> s.outcome() == Outcome.FAILED) ? Result.FAILED : Result.INCOMPLETE, null);
            }
            Optional<Stage> open = stages.stream().filter(s -> s.outcome() == Outcome.NOT_SHOWN).findFirst();
            if (open.isPresent()) {
                stages.add(new Stage(STAGES.get(5), Outcome.NOT_RUN, "There is only a diff and no branch, because \"" + open.get().name() + "\" could not be shown.", List.of()));
                return report(Result.INCOMPLETE, null);
            }
            stages.add(new Stage(STAGES.get(5), Outcome.PASSED, copy.commit() == null
                    ? "The change is ready as a diff. The folder has no Git history, so there is nothing to add a branch to."
                    : "The change is ready to become a branch with one commit. Nothing was changed in your folder.", List.of()));
            return report(Result.PASSED, null);
        }

        private void step(String text) {
            progress.accept("Step " + Math.min(stages.size() + 1, STAGES.size()) + " of " + STAGES.size() + ": " + text);
        }

        private List<Finding> scan() throws IOException {
            ProjectScan.Options source = new ProjectScan.Options(List.of(), options.mavenRepository(), false, List.of(), false);
            return new ProjectScan(source, text -> { }).run(copy.project(), Product.VERSION).findings();
        }

        // ---------------------------------------------------------------- 2: patch

        private boolean patch(Workspace project) throws IOException, InterruptedException {
            Set<String> changed = new TreeSet<>(change.files().keySet());
            Set<String> added = changed.stream().filter(f -> !project.exists(f)).collect(Collectors.toCollection(TreeSet::new));
            for (Map.Entry<String, String> file : change.files().entrySet()) {
                project.write(file.getKey(), file.getValue());
            }
            diff = Repository.diff(copy, changed);
            if (diff.isBlank()) {
                stages.add(new Stage(STAGES.get(1), Outcome.FAILED, "The recipe changed nothing.", List.of()));
                return false;
            }
            long lines = diff.lines().filter(l -> l.startsWith("+") && !l.startsWith("+++") || l.startsWith("-") && !l.startsWith("---")).count();
            List<Check> checks = new ArrayList<>();
            changed.forEach(f -> checks.add(new Check(added.contains(f) ? "Added a file" : "Changed a file", Outcome.PASSED, f)));
            Set<String> unsaved = new TreeSet<>(changed);
            String prefix = copy.prefix().isEmpty() ? "" : copy.prefix() + "/";
            unsaved.removeIf(f -> !copy.edited().contains(prefix + f));
            if (!unsaved.isEmpty()) {
                checks.add(new Check("Your folder has other changes", Outcome.NOT_SHOWN, String.join(", ", unsaved) + " has changes that are not committed. They are not part of this test."));
            }
            stages.add(new Stage(STAGES.get(1), Outcome.PASSED, count(changed.size(), "file") + ", " + count((int) lines, "line") + " added or removed. " + change.summary(), checks));
            return true;
        }

        // ---------------------------------------------------------------- 3 and 4: build, test, check

        private TestRun earlier;

        private boolean changes(String ending) {
            return change.files().keySet().stream().anyMatch(f -> f.endsWith(ending));
        }

        /** A draft in a language that is not built here. The new scan still says something about it. */
        private boolean unbuilt() {
            stages.add(new Stage(STAGES.get(2), Outcome.NOT_SHOWN, "This version builds and tests only Java projects with Maven. Run the tests of this project yourself.", List.of()));
            return unchecked();
        }

        private boolean unchecked() {
            stages.add(new Stage(STAGES.get(3), Outcome.NOT_SHOWN, "Checks belong to recipes. No program here knows what this draft should do, so a person has to judge it.", List.of()));
            return true;
        }

        private boolean buildAndCheck() throws IOException, InterruptedException {
            boolean java = changes(".java");
            if (!build.isMaven() && java) {
                stages.add(new Stage(STAGES.get(2), Outcome.NOT_SHOWN, "The project has no pom.xml in its main folder. This version can only build Maven projects.", List.of()));
                return false;
            }
            if (earlier != null && !earlier.built()) {
                stages.add(new Stage(STAGES.get(2), Outcome.NOT_SHOWN, "The project does not build in the container even without the change, so nothing can be concluded.",
                        List.of(new Check("Build before the change", Outcome.FAILED, earlier.problem()))));
                return draft != null && unchecked();
            }
            step("building and testing the changed copy");
            ProjectBuild.After after = build.after(change.checks());
            Stage tested = build.isMaven() ? tests(earlier, after.tests(), java, build.part()) : new Stage(STAGES.get(2), Outcome.PASSED,
                    "There is nothing to build: the change is in a settings file and the project has no Maven build.", List.of());
            stages.add(tested);
            if (tested.outcome() == Outcome.FAILED) {
                return false;
            }
            if (draft != null) {
                return unchecked();
            }
            boolean failed = after.checks().stream().anyMatch(c -> c.outcome() == Outcome.FAILED);
            long passed = after.checks().stream().filter(c -> c.outcome() == Outcome.PASSED).count();
            stages.add(new Stage(STAGES.get(3), failed ? Outcome.FAILED : passed == 0 ? Outcome.NOT_SHOWN : Outcome.PASSED,
                    passed + " of " + count(after.checks().size(), "check") + " passed.", after.checks()));
            return !failed && passed > 0;
        }

        /**
         * @param java whether the change is in code, which only tests can judge
         * @param part the module that was built instead of the whole project, or empty
         */
        private static Stage tests(TestRun before, TestRun after, boolean java, String part) {
            List<Check> checks = new ArrayList<>();
            if (!part.isEmpty()) {
                checks.add(new Check("The rest of the project", Outcome.NOT_SHOWN, "The whole project does not build in the container, even without the change. So this covers only the module "
                        + part + " and those it needs. Modules that use " + part + " were not built."));
            }
            checks.add(new Check("Before the change", Outcome.PASSED, words(before)));
            if (!after.built()) {
                checks.add(new Check("After the change", Outcome.FAILED, after.problem()));
                return new Stage(STAGES.get(2), Outcome.FAILED, "The project no longer builds.", checks);
            }
            Set<String> broken = new TreeSet<>(before.passed());
            broken.removeAll(after.passed());
            checks.add(new Check("After the change", broken.isEmpty() ? Outcome.PASSED : Outcome.FAILED, words(after)));
            broken.stream().limit(10).forEach(t -> checks.add(new Check("A test that passed before", Outcome.FAILED,
                    t + (after.failed().contains(t) ? " fails now" : " no longer runs"))));
            if (!broken.isEmpty()) {
                return new Stage(STAGES.get(2), Outcome.FAILED, count(broken.size(), "test") + " of the project passed before the change and not after it.", checks);
            }
            if (!before.failed().isEmpty()) {
                checks.add(new Check("Tests that already failed", Outcome.NOT_SHOWN, count(before.failed().size(), "test") + " failed before the change too, so they say nothing about it."));
            }
            if (before.passed().isEmpty() && java) {
                return new Stage(STAGES.get(2), Outcome.NOT_SHOWN, "The project still builds, but none of its own tests passed before the change, so nothing shows that it still works.", checks);
            }
            if (!java) {
                return new Stage(STAGES.get(2), Outcome.PASSED, "The project still builds, and its tests give the same results.", checks);
            }
            checks.add(new Check("Whether these tests reach the changed lines", Outcome.NOT_SHOWN, "This is not measured. Look for a test of the changed code before you rely on this step."));
            return new Stage(STAGES.get(2), Outcome.PASSED, "The project still builds, and all " + count(before.passed().size(), "test") + " that passed before still pass.", checks);
        }

        private static String words(TestRun run) {
            return "Built. " + count(run.passed().size(), "test") + " passed, " + run.failed().size() + " failed, " + run.skipped() + " skipped.";
        }

        // ---------------------------------------------------------------- 5: scan again

        private boolean rescan(List<Finding> before) throws IOException {
            step("scanning the changed copy");
            List<Finding> after = scan();
            List<Check> checks = new ArrayList<>();
            boolean good = true;
            Map<String, List<Finding>> old = byUse(before);
            Map<String, List<Finding>> now = byUse(after);
            String name = finding.algorithm().displayName();
            if (change.adds() == null) {
                boolean gone = now.getOrDefault(use(finding), List.of()).size() < old.get(use(finding)).size();
                good = gone;
                checks.add(new Check("The old finding is gone", gone ? Outcome.PASSED : Outcome.FAILED, name + " in " + finding.location()));
            } else {
                List<Finding> added = added(old, now).stream().filter(f -> f.algorithm().displayName().equals(change.adds()) && f.api().equals(finding.api())).toList();
                good = !added.isEmpty();
                checks.add(new Check("The better choice is there", good ? Outcome.PASSED : Outcome.FAILED,
                        good ? change.adds() + " in " + added.getFirst().location() : change.adds() + " was not found"));
            }
            for (Finding f : added(old, now)) {
                Verdict verdict = f.algorithm().verdict();
                if (f.context() != CodeContext.PRODUCTION || verdict == Verdict.OK || verdict == Verdict.UNKNOWN && f.algorithm().family().equals("TLS")) {
                    continue;
                }
                if (kept(f).isEmpty()) {
                    good = false;
                    checks.add(new Check("Nothing new needs attention", Outcome.FAILED, f.algorithm().displayName() + " is new in " + f.location()));
                }
            }
            if (good) {
                checks.add(new Check("Nothing new needs attention", Outcome.PASSED, count(before.size(), "use") + " of cryptography before, " + after.size() + " after."));
            }
            for (Kept k : change.kept()) {
                after.stream().filter(f -> kept(f).filter(k::equals).isPresent()).findFirst()
                        .ifPresent(f -> checks.add(new Check("Kept on purpose", Outcome.PASSED, k.algorithm() + " in " + f.location() + ". " + k.reason())));
            }
            solved = before.stream().filter(f -> f.context() == CodeContext.PRODUCTION && f.algorithm().verdict() != Verdict.OK && f.algorithm().verdict() != Verdict.UNKNOWN)
                    .filter(f -> now.getOrDefault(use(f), List.of()).size() < old.get(use(f)).size())
                    .map(f -> f.algorithm().displayName() + " in " + f.location()).distinct().toList();
            stages.add(new Stage(STAGES.get(4), good ? Outcome.PASSED : Outcome.FAILED,
                    !good ? "The new scan does not show what it should." : change.adds() == null ? name + " is gone, and nothing new needs attention."
                            : change.adds() + " is now offered, and nothing new needs attention.", checks));
            return good;
        }

        private Optional<Kept> kept(Finding f) {
            return change.kept().stream().filter(k -> k.path().equals(f.location().path()) && k.algorithm().equals(f.algorithm().displayName())).findFirst();
        }

        private static List<Finding> added(Map<String, List<Finding>> old, Map<String, List<Finding>> now) {
            List<Finding> added = new ArrayList<>();
            now.forEach((use, all) -> {
                int before = old.getOrDefault(use, List.of()).size();
                if (all.size() > before) {
                    added.addAll(all.subList(before, all.size()));
                }
            });
            return added;
        }

        /** Findings by what they are and where, without the line. Two equal uses in one method are told apart only by their number. */
        private static Map<String, List<Finding>> byUse(List<Finding> all) {
            return all.stream().collect(Collectors.groupingBy(Run::use, LinkedHashMap::new, Collectors.mapping(Function.identity(), Collectors.toList())));
        }

        private static String use(Finding f) {
            Location l = f.location();
            return String.join("|", l.path(), l.symbol(), f.api(), String.valueOf(f.rawValue()), f.algorithm().displayName());
        }

        // ---------------------------------------------------------------- report

        private FixReport report(Result result, WrittenPlan plan) {
            if (plan == null) {
                for (int i = stages.size(); i < STAGES.size(); i++) {
                    stages.add(new Stage(STAGES.get(i), Outcome.NOT_RUN, "An earlier step ended the run.", List.of()));
                }
            }
            String title = plan != null ? plan.title() : recipe.title();
            return new FixReport(finding.id(), finding.algorithm().displayName(), finding.location().toString(), plan == null ? recipe.id() : null, title,
                    change == null ? "" : change.summary(), result, List.copyOf(stages), diff, change == null ? Map.of() : change.files(), solved,
                    change == null ? List.of() : change.caveats(), plan, copy.commit(), build == null ? List.of() : build.images(), Product.VERSION,
                    (System.nanoTime() - clock) / 1e9);
        }
    }

    private static String count(int number, String what) {
        return number + " " + what + (number == 1 ? "" : "s");
    }
}
