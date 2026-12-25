package io.cryptoatlas.fix;

import io.cryptoatlas.collector.git.Command;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import org.xml.sax.SAXException;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

/**
 * One run of a project's build and its own tests.
 *
 * @param built   whether everything compiled
 * @param problem end of the build's output when it did not
 */
record TestRun(boolean built, String problem, Set<String> passed, Set<String> failed, int skipped) {

    static TestRun read(Command.Result result, Path reports) throws IOException {
        Set<String> passed = new TreeSet<>();
        Set<String> failed = new TreeSet<>();
        int skipped = 0;
        if (Files.isDirectory(reports)) {
            List<Path> files;
            try (Stream<Path> all = Files.list(reports)) {
                files = all.filter(f -> f.toString().endsWith(".xml") && Files.isRegularFile(f, LinkOption.NOFOLLOW_LINKS)).sorted().toList();
            }
            for (Path file : files) {
                NodeList cases = parse(file).getElementsByTagName("testcase");
                for (int i = 0; i < cases.getLength(); i++) {
                    Element test = (Element) cases.item(i);
                    String name = test.getAttribute("classname") + "." + test.getAttribute("name");
                    if (test.getElementsByTagName("failure").getLength() + test.getElementsByTagName("error").getLength() > 0) {
                        failed.add(name);
                    } else if (test.getElementsByTagName("skipped").getLength() > 0) {
                        skipped++;
                    } else {
                        passed.add(name);
                    }
                }
            }
        }
        passed.removeAll(failed);
        String problem = result.ok() ? "" : result.timedOut() ? "The build took too long and was stopped." : errors(result);
        return new TestRun(result.ok(), problem, passed, failed, skipped);
    }

    int tests() {
        return passed.size() + failed.size();
    }

    private static String errors(Command.Result result) {
        List<String> errors = result.output().lines().filter(l -> l.contains("ERROR")).limit(6).toList();
        return errors.isEmpty() ? result.tail(8) : String.join("\n", errors);
    }

    private static Element parse(Path file) throws IOException {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            return factory.newDocumentBuilder().parse(file.toFile()).getDocumentElement();
        } catch (ParserConfigurationException | SAXException e) {
            throw new IOException("A test report of the project could not be read: " + e.getMessage(), e);
        }
    }
}
