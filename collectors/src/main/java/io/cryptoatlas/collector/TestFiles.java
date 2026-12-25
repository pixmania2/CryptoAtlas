package io.cryptoatlas.collector;

import java.util.regex.Pattern;

/** Tells what belongs to a project's tests from what is delivered. */
public final class TestFiles {

    /**
     * The folders that Maven and Gradle use, and a folder named test at the top of the project. Deeper folders with
     * that name do not count, because they can hold the settings of a test environment.
     */
    private static final Pattern FOLDER = Pattern.compile("(^|/)src/(test|it|integrationTest|testFixtures)/|(^|/)test/resources/|^tests?/");
    private static final Pattern CLASS = Pattern.compile(".*/(Test\\w*|\\w+(Test|Tests|IT))\\.java");

    private static final Pattern SCRIPT = Pattern.compile("(^|/)(tests?|__tests__|__mocks__|spec|e2e|cypress|testing)/|(^|/)(test_[^/]*|[^/]*_test|conftest)\\.pyw?$"
            + "|[.-](test|spec|e2e|stories)\\.[mc]?[jt]sx?$");

    private TestFiles() {
    }

    /** @param path relative to the project, with forward slashes */
    public static boolean contains(String path) {
        return FOLDER.matcher(path).find() || CLASS.matcher("/" + path).matches();
    }

    /** JavaScript and Python projects keep tests in more places, and next to the code. */
    public static boolean isScriptTest(String path) {
        return SCRIPT.matcher(path).find();
    }
}
