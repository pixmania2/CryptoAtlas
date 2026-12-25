package io.cryptoatlas.collector.git;

import io.cryptoatlas.core.drift.Point;
import io.cryptoatlas.core.drift.Revision;
import io.cryptoatlas.core.drift.Use;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GitHistoryTest {

    private static final LocalDate TODAY = LocalDate.of(2027, 1, 15);
    private static final String RSA = "KeyPairGenerator.getInstance(\"RSA\")";
    private static final String DIGEST = "MessageDigest.getInstance(\"MD5\")";

    @TempDir
    Path temporary;
    private Path repository;
    private Path project;
    private Path libraries;

    @BeforeEach
    void start() throws Exception {
        libraries = Files.createDirectory(temporary.resolve("libraries"));
        repository = Files.createDirectory(temporary.resolve("repo"));
        project = Files.createDirectory(repository.resolve("shop"));
        git("init", "-q", "-b", "main");
        write("Old.java", type("Old", DIGEST));
        commit("Start the shop");
    }

    private void git(String... arguments) throws Exception {
        Git.must(Git.run(repository, arguments));
    }

    private String commit(String message) throws Exception {
        git("add", "-A");
        git("-c", "user.name=Ada", "-c", "user.email=ada@localhost", "-c", "commit.gpgSign=false", "commit", "-q", "-m", message);
        return Git.run(repository, "rev-parse", "HEAD").output().strip();
    }

    private void write(String file, String text) throws IOException {
        Files.createDirectories(project.resolve(file).getParent());
        Files.writeString(project.resolve(file), text);
    }

    private static String type(String name, String... calls) {
        StringBuilder text = new StringBuilder("import java.security.*;\nclass " + name + " {\n");
        for (int i = 0; i < calls.length; i++) {
            text.append("    Object make").append(i).append("() throws Exception {\n        return ").append(calls[i]).append(";\n    }\n");
        }
        return text.append("}\n").toString();
    }

    private ChangeCheck check(String base) throws Exception {
        return ChangeCheck.run(project, base, "HEAD", libraries, TODAY);
    }

    private static List<String> names(List<Use> uses) {
        return uses.stream().map(u -> u.algorithm() + " " + u.path()).toList();
    }

    @Test
    void aPlantedKeyGeneratorIsBlockedAndOldFindingsAreNot() throws Exception {
        git("checkout", "-q", "-b", "change");
        write("Clean.java", type("Clean", "MessageDigest.getInstance(\"SHA-256\")"));
        commit("Add a digest");
        assertTrue(check("main").gate().passes());

        write("Keys.java", type("Keys", RSA));
        commit("Add a key");
        ChangeCheck check = check("main");
        assertEquals(1, check.gate().blocked().size());
        assertEquals("Keys.java", check.gate().blocked().getFirst().path());
        assertEquals(1, check.gate().comparison().same());
    }

    @Test
    void whatOthersMergedInTheMeantimeIsNotBlamedOnTheChange() throws Exception {
        git("checkout", "-q", "-b", "change");
        write("Clean.java", type("Clean"));
        commit("Work");
        git("checkout", "-q", "main");
        write("Keys.java", type("Keys", RSA));
        commit("Somebody else adds a key");
        git("checkout", "-q", "change");
        assertTrue(check("main").gate().passes());
        assertTrue(check("main").gate().comparison().removed().isEmpty());
    }

    @Test
    void aRenamedFileIsNotNew() throws Exception {
        git("checkout", "-q", "-b", "change");
        Files.delete(project.resolve("Old.java"));
        write("deep/Digests.java", type("Digests", DIGEST));
        commit("Rename a class");
        ChangeCheck check = check("main");
        assertTrue(check.gate().passes());
        assertEquals(1, check.gate().comparison().moved().size());
    }

    @Test
    void codeThatIsCarriedOverToAnotherClassIsNotNewButACopyIs() throws Exception {
        String carried = """
                    byte[] fingerprintOfTheWholeFile(byte[] content) throws Exception {
                        MessageDigest digestOfTheContent = MessageDigest.getInstance("MD5");
                        return digestOfTheContent.digest(content);
                    }
                """;
        write("Large.java", "import java.security.*;\nclass Large {\n    int one;\n    int two;\n    int three;\n    int four;\n" + carried + "}\n");
        commit("A large class");
        git("checkout", "-q", "-b", "change");
        write("Small.java", "import java.security.*;\nclass Small {\n" + carried.replace("fingerprintOfTheWholeFile", "fingerprint") + "}\n");
        write("Large.java", "import java.security.*;\nclass Large {\n    int one;\n    int two;\n    int three;\n    int four;\n" + carried + "}\n");
        commit("Copy a method");
        assertFalse(check("main").gate().passes());
        write("Large.java", "import java.security.*;\nclass Large {\n    int one;\n    int two;\n    int three;\n    int four;\n}\n");
        commit("Remove the original");
        ChangeCheck check = check("main");
        assertEquals(1, check.gate().comparison().moved().size(), check.gate().toString());
        assertTrue(check.gate().passes());
    }

    @Test
    void aChangeCannotLoosenItsOwnRules() throws Exception {
        git("checkout", "-q", "-b", "change");
        write("Keys.java", type("Keys", RSA));
        write("atlas.yaml", "policy: {block: []}\nexclude: [Keys.java]\n");
        commit("Hide a key");
        ChangeCheck check = check("main");
        assertEquals(1, check.gate().blocked().size());
        assertTrue(check.notes().getFirst().contains("edits the policy"));
    }

    @Test
    void anExceptionOfTheChangeCountsAndIsShown() throws Exception {
        git("checkout", "-q", "-b", "change");
        write("Keys.java", type("Keys", RSA));
        write("atlas.yaml", "exceptions: [{algorithm: 'RSA*', path: Keys.java, owner: Ada, reason: Partner, until: 2027-02-01}]\n");
        commit("Ask for an exception");
        ChangeCheck check = check("main");
        assertTrue(check.gate().passes());
        assertEquals(1, check.gate().excused().size());
        assertEquals("Ada", check.newExceptions().getFirst().owner());
        assertFalse(ChangeCheck.run(project, "main", "HEAD", libraries, LocalDate.of(2027, 2, 2)).gate().passes());
        write("atlas.yaml", "exceptions: [{algorithm: 'RSA*'}]\n");
        commit("Forget the owner");
        assertThrows(IOException.class, () -> check("main"));
    }

    @Test
    void checksFilesBeforeTheyAreCommitted() throws Exception {
        write(".gitignore", "build/\n");
        write("build/Made.java", type("Made", RSA));
        write("Keys.java", type("Keys", RSA));
        ChangeCheck check = ChangeCheck.run(project, "main", null, libraries, TODAY);
        assertEquals(List.of("Keys.java"), check.gate().blocked().stream().map(Use::path).toList());
        String status = Git.run(repository, "status", "--porcelain").output();
        assertTrue(status.contains("Keys.java") && !status.contains("A "), status);
    }

    @Test
    void aCopyWithoutOldCommitsSaysWhatToDo() throws Exception {
        write("Clean.java", type("Clean"));
        commit("Second");
        Path shallow = temporary.resolve("shallow");
        Git.must(Git.run(temporary, "clone", "-q", "--depth", "1", repository.toUri().toString(), shallow.toString()));
        IOException e = assertThrows(IOException.class, () -> ChangeCheck.run(shallow.resolve("shop"), "HEAD~1", "HEAD", libraries, TODAY));
        assertTrue(e.getMessage().contains("fetch-depth"), e.getMessage());
        assertThrows(IOException.class, () -> ChangeCheck.run(temporary, "main", "HEAD", libraries, TODAY));
        assertThrows(IOException.class, () -> check("--output=x"));
    }

    @Test
    void replayShowsWhenEachUseCameAndWent() throws Exception {
        git("tag", "v1");
        write("Clean.java", type("Clean"));
        commit("Nothing to see");
        write("Keys.java", type("Keys", RSA));
        String planted = commit("Add keys");
        write("More.java", type("More"));
        commit("More work");
        git("tag", "v2");
        Files.delete(project.resolve("Old.java"));
        write("Notes.java", type("Notes"));
        String last = commit("Remove MD5");

        Replay replay = new Replay(GitProject.open(project), libraries, temporary.resolve("work"));
        List<Revision> chosen = replay.choose(Replay.Steps.AUTO, 10);
        assertEquals(List.of("v1", "v2", last.substring(0, 10)), chosen.stream().map(Revision::name).toList());
        assertEquals(5, replay.choose(Replay.Steps.COMMITS, 10).size());

        List<Point> points = new ArrayList<>();
        replay.run(chosen, (p, n, total) -> points.add(p));
        assertEquals("Start the shop", points.get(0).added().getFirst().by().subject());
        assertEquals(1, points.get(1).added().size());
        assertEquals(planted, points.get(1).added().getFirst().by().hash());
        assertEquals(List.of("MD5 Old.java"), names(points.get(2).removed()));
        try (var left = Files.list(temporary.resolve("work"))) {
            assertEquals(0, left.count(), "the temporary copy is deleted");
        }
        assertEquals("", Git.run(repository, "status", "--porcelain").output());
    }

    @Test
    void programsThatTheRepositoryNamesAreNotRun() throws Exception {
        write(".gitattributes", "*.java filter=evil diff=evil\n");
        write("Keys.java", type("Keys", RSA));
        commit("Add keys");
        Path ran = temporary.resolve("ran");
        String evil = "echo x >> '" + ran.toString().replace('\\', '/') + "'; cat";
        for (String name : List.of("filter.evil.smudge", "filter.evil.process", "diff.evil.textconv", "diff.evil.command", "gpg.program", "core.fsmonitor", "core.pager")) {
            git("config", name, evil);
        }
        git("config", "log.showSignature", "true");
        assertFalse(ChangeCheck.run(project, "HEAD~1", "HEAD", libraries, TODAY).gate().passes());
        Replay replay = new Replay(GitProject.open(project), libraries, null);
        List<Point> points = new ArrayList<>();
        replay.run(replay.choose(Replay.Steps.COMMITS, 5), (p, n, total) -> points.add(p));
        assertEquals("Add keys", points.get(1).added().getFirst().by().subject());
        assertFalse(Files.exists(ran));
    }

    @Test
    void spreadsTheChosenMomentsEvenly() {
        assertEquals(List.of(1, 4, 7, 10), Replay.spread(List.of(1, 2, 3, 4, 5, 6, 7, 8, 9, 10), 4));
        assertEquals(List.of(1, 2), Replay.spread(List.of(1, 2), 4));
    }
}
