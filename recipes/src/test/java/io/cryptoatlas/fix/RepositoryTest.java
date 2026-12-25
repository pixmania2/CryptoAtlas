package io.cryptoatlas.fix;

import io.cryptoatlas.collector.git.Command;
import io.cryptoatlas.collector.git.Git;
import io.cryptoatlas.fix.FixReport.Outcome;
import io.cryptoatlas.fix.FixReport.Result;
import io.cryptoatlas.fix.FixReport.Stage;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.FileStore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RepositoryTest {

    @TempDir
    Path folder;
    private Path repository;

    @BeforeEach
    void makeRepository() throws Exception {
        repository = Files.createDirectories(folder.resolve("their repository"));
        git("init", "-q", "-b", "main");
        git("config", "user.name", "Ada Example");
        git("config", "user.email", "ada@example.org");
        Files.createDirectories(repository.resolve("shop/src"));
        Files.writeString(repository.resolve("shop/src/a.txt"), "one\n");
        git("add", "-A");
        git("commit", "-q", "-m", "First");
    }

    private String git(String... arguments) throws IOException, InterruptedException {
        List<String> command = new java.util.ArrayList<>(List.of("git"));
        command.addAll(List.of(arguments));
        Command.Result result = Command.run(command, repository, Map.of(), Duration.ofSeconds(30));
        assertTrue(result.ok(), result.output());
        return result.output().strip();
    }

    private FixReport report(String commit) {
        return new FixReport("CA-0123", "MD5", "src/a.txt:1", "java-digest", "Replace it", "A summary.", Result.PASSED,
                List.of(new Stage("Match", Outcome.PASSED, "It fits.", List.of())), "", Map.of("src/a.txt", "two\n"), List.of(), List.of("Mind this."), null, commit, List.of(), "0.5.0", 1);
    }

    @Test
    void addsABranchInTheOwnersNameAndTouchesNothingElse() throws Exception {
        Path shop = repository.resolve("shop");
        Files.writeString(shop.resolve("src/a.txt"), "not committed\n");
        // Any of these would leave a file behind if a hook ran.
        for (String hook : List.of("pre-commit", "post-commit", "post-checkout", "reference-transaction")) {
            Path file = repository.resolve(".git/hooks/" + hook);
            Files.createDirectories(file.getParent());
            Files.writeString(file, "#!/bin/sh\ntouch '" + folder.resolve("hook-ran").toString().replace('\\', '/') + "'\n");
            file.toFile().setExecutable(true);
        }
        String status = git("status", "--porcelain");
        String head = git("rev-parse", "HEAD");
        Files.deleteIfExists(folder.resolve("hook-ran"));

        String branch = Repository.createBranch(shop, report(head), folder.resolve("work"));

        assertFalse(Files.exists(folder.resolve("hook-ran")));
        assertEquals("crypto-atlas/java-digest-0123", branch);
        assertEquals("Ada Example <ada@example.org>|Ada Example|" + head, git("log", "-1", "--format=%an <%ae>|%cn|%P", branch));
        assertEquals("two", git("show", branch + ":shop/src/a.txt"));
        assertTrue(git("log", "-1", "--format=%B", branch).contains("Mind this."));
        assertEquals("main", git("branch", "--show-current"));
        assertEquals(head, git("rev-parse", "main"));
        assertEquals(status, git("status", "--porcelain"));
        assertEquals("not committed\n", Files.readString(shop.resolve("src/a.txt")));

        Git.delete(folder.resolve("work"));
        assertEquals("crypto-atlas/java-digest-0123-2", Repository.createBranch(shop, report(head), folder.resolve("work")));
    }

    @Test
    void copiesTheLastCommitAndNamesWhatIsNotInIt() throws Exception {
        Files.writeString(repository.resolve("shop/src/a.txt"), "not committed\n");
        Repository.Copy copy = Repository.copy(repository.resolve("shop"), folder.resolve("copy"));
        assertEquals("one\n", Files.readString(copy.project().resolve("src/a.txt")));
        assertEquals("shop", copy.prefix());
        assertEquals(List.of("shop/src/a.txt"), copy.edited());
    }

    @Test
    void windowsLineBreaksAreNoChange() throws Exception {
        git("config", "core.autocrlf", "true");
        Files.delete(repository.resolve("shop/src/a.txt"));
        git("checkout", "-q", "--", ".");
        assertEquals("one\r\n", Files.readString(repository.resolve("shop/src/a.txt")));
        assertEquals(List.of(), Repository.copy(repository.resolve("shop"), folder.resolve("copy")).edited());
    }

    @Test
    void keepsEveryLetterOfALongDiff() throws Exception {
        Repository.Copy copy = Repository.copy(repository.resolve("shop"), folder.resolve("copy"));
        String text = "a" + "é€".repeat(20_000) + "\n";
        Files.writeString(copy.project().resolve("src/a.txt"), text);
        assertTrue(Repository.diff(copy, List.of("src/a.txt")).contains("+" + text));
    }

    /** The temporary folder is often on another drive than the project, and Git cannot link files between drives. */
    @Test
    void copiesToAnotherDrive() throws Exception {
        Path other = Stream.of(Path.of("/dev/shm"), Path.of("target").toAbsolutePath()).filter(Files::isDirectory)
                .filter(p -> !store(p).equals(store(repository))).findFirst().orElse(null);
        Assumptions.assumeTrue(other != null, "this computer has only one drive to test with");
        Path target = Files.createTempDirectory(other, "atlas-test");
        try {
            assertEquals("one\n", Files.readString(Repository.copy(repository.resolve("shop"), target.resolve("copy")).project().resolve("src/a.txt")));
            assertTrue(Repository.createBranch(repository.resolve("shop"), report(git("rev-parse", "HEAD")), target.resolve("work")).startsWith("crypto-atlas/"));
        } finally {
            Git.delete(target);
        }
    }

    private static FileStore store(Path path) {
        try {
            return Files.getFileStore(path);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Test
    void copiesAFolderWithoutHistory() throws Exception {
        Path plain = Files.createDirectories(folder.resolve("plain/target")).getParent();
        Files.writeString(plain.resolve("b.txt"), "b");
        Files.writeString(plain.resolve("target/made.txt"), "made");
        Repository.Copy copy = Repository.copy(plain, folder.resolve("copy"));
        assertNull(copy.commit());
        assertTrue(Files.exists(copy.project().resolve("b.txt")));
        assertFalse(Files.exists(copy.project().resolve("target")));
        assertFalse(Files.exists(plain.resolve(".git")));
        assertThrows(IOException.class, () -> Repository.createBranch(plain, report(null), folder.resolve("work")));
    }

    @Test
    void readsTestReportsAndTheJavaVersion() throws Exception {
        Path reports = Files.createDirectories(folder.resolve("tests"));
        Files.writeString(reports.resolve("1.xml"), """
                <testsuite><testcase classname="a.B" name="good"/><testcase classname="a.B" name="bad"><failure/></testcase>
                <testcase classname="a.B" name="crash"><error/></testcase><testcase classname="a.B" name="not"><skipped/></testcase></testsuite>""");
        TestRun run = TestRun.read(new Command.Result(0, false, ""), reports);
        assertEquals(java.util.Set.of("a.B.good"), run.passed());
        assertEquals(java.util.Set.of("a.B.bad", "a.B.crash"), run.failed());
        assertEquals(1, run.skipped());
        Files.writeString(reports.resolve("2.xml"), "<!DOCTYPE x [<!ENTITY e SYSTEM \"file:///etc/passwd\">]><x>&e;</x>");
        assertThrows(IOException.class, () -> TestRun.read(new Command.Result(0, false, ""), reports));

        Files.writeString(folder.resolve("pom.xml"), "<project><properties><java.version>1.8</java.version></properties></project>");
        assertEquals(17, ProjectBuild.javaVersion(folder));
        Files.createDirectories(folder.resolve("m"));
        Files.writeString(folder.resolve("m/pom.xml"), "<project><properties><maven.compiler.release>21</maven.compiler.release></properties></project>");
        assertEquals(21, ProjectBuild.javaVersion(folder));
    }
}
