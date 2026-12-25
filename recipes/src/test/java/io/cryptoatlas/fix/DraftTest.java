package io.cryptoatlas.fix;

import io.cryptoatlas.collector.git.Git;
import io.cryptoatlas.fix.Draft.Edit;
import io.cryptoatlas.fix.FixReport.Outcome;
import io.cryptoatlas.fix.FixReport.Result;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DraftTest {

    private static final String CODE = "import hashlib\n\n\ndef name(data):\n    return hashlib.md5(data).hexdigest()\n";

    @TempDir
    Path folder;

    private FixReport run(String code, Edit... edits) throws Exception {
        TestProject project = new TestProject(folder).with("app/names.py", code);
        Path home = Files.createTempDirectory("fix-home");
        try {
            return new FixLab(TestProject.options(home), t -> { }).run(folder, project.finding("MD5", "names.py").id(),
                    new Draft("test-model", "Uses SHA-256.", List.of("Old names no longer match."), List.of(edits)));
        } finally {
            Git.delete(home);
        }
    }

    @Test
    void aGoodDraftIsScannedAgainButNeverCountsAsProven() throws Exception {
        FixReport report = run(CODE, new Edit("app/names.py", "hashlib.md5(data)", "hashlib.sha256(data)"));
        assertEquals(Result.INCOMPLETE, report.result());
        assertEquals(List.of(Outcome.PASSED, Outcome.PASSED, Outcome.NOT_SHOWN, Outcome.NOT_SHOWN, Outcome.PASSED, Outcome.NOT_RUN),
                report.stages().stream().map(FixReport.Stage::outcome).toList());
        assertEquals(List.of("return hashlib.sha256(data).hexdigest()"), TestProject.added(report));
        assertEquals("ai-draft", report.recipe());
        assertTrue(report.caveats().getFirst().startsWith("test-model wrote this"));
        assertTrue(report.caveats().contains("The model says: Old names no longer match."));
    }

    @Test
    void aDraftThatBringsInAnotherWeakAlgorithmFails() throws Exception {
        FixReport report = run(CODE, new Edit("app/names.py", "hashlib.md5(data)", "hashlib.sha1(data)"));
        assertEquals(Result.FAILED, report.result());
        assertEquals(Outcome.FAILED, report.stages().get(4).outcome());
    }

    @Test
    void aDraftThatDoesNotFitTheCommitChangesNothing() throws Exception {
        FixReport report = run(CODE, new Edit("app/names.py", "hashlib.md5(text)", "hashlib.sha256(text)"));
        assertEquals(Result.PLAN, report.result());
        assertTrue(report.plan().why().contains("ask for a new draft"), report.plan().why());
    }

    @Test
    void lineEndingsStayAsTheyWere() {
        Edit edit = new Edit("a", "one\ntwo", "one\n1.5\ntwo");
        assertEquals("one\r\n1.5\r\ntwo\r\n", Draft.apply("one\r\ntwo\r\n", edit));
        assertEquals("one\n1.5\ntwo\n", Draft.apply("one\ntwo\n", edit));
        assertNull(Draft.apply("one\ntwo\none\ntwo\n", edit), "it is not clear which place is meant");
    }
}
