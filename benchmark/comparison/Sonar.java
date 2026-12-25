import org.pqca.indexing.java.JavaIndexService;
import org.pqca.indexing.python.PythonIndexService;
import org.pqca.scanning.java.JavaScannerService;
import org.pqca.scanning.python.PythonScannerService;

import java.io.File;
import java.util.List;

/**
 * Runs the rules of sonar-cryptography on a folder and writes its CBOM, for docs/comparison.md. The project has no command
 * of its own for that. This takes the same steps as the GitHub action that the project offers, and reads test code too.
 *
 * <p>Usage: {@code java -cp ... [-Dskip=REGEX,REGEX] Sonar FOLDER OUTPUT.json [JARS]...}
 */
public class Sonar {

    public static void main(String[] args) throws Exception {
        File folder = new File(args[0]).getCanonicalFile();
        String skip = System.getProperty("skip");
        List<String> skipped = skip == null ? List.of() : List.of(skip.split(","));

        var javaFiles = new JavaIndexService(folder);
        javaFiles.setExcludePatterns(skipped);
        var javaScanner = new JavaScannerService(folder);
        javaScanner.setRequireBuild(false);
        javaScanner.addJavaDependencyJar(folder.getPath());
        for (int i = 2; i < args.length; i++) {
            javaScanner.addJavaDependencyJar(args[i]);
        }
        javaScanner.addJavaClassDir(folder.getPath());
        var cbom = javaScanner.scan(javaFiles.index(null)).cbom();

        var pythonFiles = new PythonIndexService(folder);
        pythonFiles.setExcludePatterns(skipped);
        var python = new PythonScannerService(folder).scan(pythonFiles.index(null)).cbom();
        if (cbom == null) {
            cbom = python;
        } else if (python != null) {
            cbom.merge(python);
        }
        if (cbom != null) {
            cbom.write(args[1]);
        }
    }
}
