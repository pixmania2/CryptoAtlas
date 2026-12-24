package io.cryptoatlas.benchmark;

import io.cryptoatlas.collector.ProjectScan;
import io.cryptoatlas.collector.network.NetworkProbe;
import io.cryptoatlas.collector.runtime.JvmRecorder;
import io.cryptoatlas.collector.runtime.RecordingReader;
import io.cryptoatlas.core.model.Conflict;
import io.cryptoatlas.core.model.Finding;
import io.cryptoatlas.core.model.Resolution;
import io.cryptoatlas.core.model.ScanResult;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.tools.ToolProvider;
import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Scores the collectors other than Java source, on a lab that is compiled, running and serving HTTPS. */
class EvidenceTest {

    private static final int REQUIRED = 95;

    @TempDir
    static Path work;
    private static Path root;
    private static Path lab;
    private static Process app;
    private static int port;
    private static Path recording;

    @BeforeAll
    static void runTheLab() throws Exception {
        root = Path.of("..").toRealPath();
        lab = root.resolve("lab");
        Path classes = compile("lab");
        String classpath = String.join(File.pathSeparator, classes.toString(), lab.resolve("app/src/main/resources").toString(),
                System.getProperty("java.class.path"));
        app = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-cp", classpath,
                "com.fernway.app.Fernway", "0", "120").redirectError(ProcessBuilder.Redirect.DISCARD).start();
        BufferedReader out = app.inputReader();
        String line = out.readLine();
        assertNotNull(line, "The lab app did not start");
        port = Integer.parseInt(line.substring(line.lastIndexOf(':') + 1));

        recording = work.resolve("lab.jfr");
        assertEquals(List.of(), JvmRecorder.record(String.valueOf(app.pid()), Duration.ofSeconds(4), recording));
    }

    @AfterAll
    static void stop() {
        if (app != null) {
            app.destroy();
        }
    }

    private static Path compile(String folder) throws IOException {
        Path out = Files.createDirectories(work.resolve("classes").resolve(folder));
        List<String> arguments = new ArrayList<>(List.of("-g", "-nowarn", "-proc:none", "-d", out.toString(), "-cp", System.getProperty("java.class.path")));
        try (Stream<Path> files = Files.walk(root.resolve(folder))) {
            files.map(Path::toString).filter(f -> f.endsWith(".java") && f.replace('\\', '/').contains("/src/main/")).forEach(arguments::add);
        }
        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null, arguments.toArray(String[]::new)));
        return out;
    }

    private static void check(String what, Benchmark.Score score) {
        System.out.println(what);
        Benchmark.print(score);
        assertTrue(score.caught() >= REQUIRED, () -> "missed " + score.missed());
        assertTrue(score.correct() >= REQUIRED, () -> "wrongly reported " + score.extra());
    }

    @ParameterizedTest
    @ValueSource(strings = {"lab", "benchmark/regression/first", "benchmark/regression/second"})
    void compiledCode(String folder) throws Exception {
        check("Compiled code of " + folder, Benchmark.scoreCompiled(root.resolve(folder), List.of(compile(folder)), List.of()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"lab", "benchmark/regression/settings", "benchmark/regression/settings-second",
            "benchmark/regression/settings-third", "benchmark/regression/settings-fourth"})
    void settingsAndKeys(String folder) throws Exception {
        check("Settings in " + folder, Benchmark.scoreSettings(root.resolve(folder)));
    }

    @Test
    void runningProgram() throws Exception {
        List<Finding> seen = new RecordingReader(name -> null).read(List.of(recording)).findings();

        check("Recording of the lab", Benchmark.scoreObserved(lab, "recording", seen.stream().filter(f -> !f.api().startsWith("certificate")
                && !f.api().startsWith("signature on")).toList()));
    }

    @Test
    void server() throws Exception {
        List<Finding> served = NetworkProbe.probe("tls://localhost:" + port).findings();

        List<String> asked = List.of("TLS version", "certificate CN=localhost");
        check("Server of the lab", Benchmark.scoreObserved(lab, "network", served.stream().filter(f -> asked.contains(f.api())).toList()));
    }

    /** What the milestone is accepted on: source cannot name these algorithms, and a recording does. */
    @Test
    void namesHiddenAlgorithmsAtRunTime() throws Exception {
        ScanResult source = scan(lab, List.of(), false);
        ScanResult joined = scan(lab, List.of(recording), false);

        List<String> hidden = List.of("BatchDigest#hidden", "DailySummary#open", "Plugins#exportCipher", "Plugins#receiptMac");
        for (String method : hidden) {
            assertEquals(Resolution.UNRESOLVED, in(source, method).resolution(), method);
        }
        assertEquals(List.of("SHA-1", "SHA-1", "3DES", "HMAC-MD5"), hidden.stream().map(m -> in(joined, m).algorithm().displayName()).toList());
        assertTrue(hidden.stream().allMatch(m -> in(joined, m).seenRunning()));
        assertEquals("MD5", in(joined, "Plugins#reflected").algorithm().displayName(), "source shows no call here at all");

        Finding never = in(joined, "Plugins#retired");
        assertEquals(Resolution.UNRESOLVED, never.resolution());
        assertEquals(false, never.seenRunning());
    }

    @Test
    void reportsWhereSettingsAndServerDisagree() throws Exception {
        Path project = Files.createDirectories(work.resolve("project"));
        Files.copy(lab.resolve("app/src/main/resources/application.yml"), project.resolve("application.yml"));
        Files.copy(lab.resolve("deploy/Dockerfile"), project.resolve("Dockerfile"));
        Files.writeString(project.resolve("atlas.yaml"), "services: [{name: pay, endpoints: ['localhost:" + port + "']}]");

        ScanResult result = scan(project, List.of(), true);

        assertEquals(List.of("The server does not follow its TLS version settings",
                        "Post-quantum key exchange is switched on in the settings but the server refuses it"),
                result.conflicts().stream().map(Conflict::title).toList());
    }

    private static Finding in(ScanResult result, String method) {
        List<Finding> found = result.findings().stream().filter(f -> f.location().symbol().equals(method)).toList();
        assertEquals(1, found.size(), method + " in " + found);
        return found.getFirst();
    }

    private static ScanResult scan(Path folder, List<Path> recordings, boolean probe) throws IOException {
        return new ProjectScan(new ProjectScan.Options(List.of(), Path.of("missing"), false, recordings, probe), m -> { }).run(folder, "test");
    }
}
