package io.cryptoatlas.collector;

import io.cryptoatlas.core.model.Component;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ComponentsTest {

    @TempDir
    Path project;

    @Test
    void packagesOfEveryLanguageAreParts() throws Exception {
        file("web/package.json", "{\"name\": \"@pay/web\", \"dependencies\": {\"@pay/kit\": \"1\", \"react\": \"19\"}}");
        file("kit/package.json", "{\"name\": \"@pay/kit\"}");
        file("esm/package.json", "{\"type\": \"module\"}");
        file("score/pyproject.toml", "[project]\nname = \"pay-score\"\ndependencies = [\"Pay_Common>=1.2\", 'requests[socks]; python_version > \"3\"']\n");
        file("common/setup.py", "from setuptools import setup\nsetup(\n    name='pay.common',\n    version='1')\n");

        Map<String, List<String>> needs = Components.find(project, Estate.read(project)).stream()
                .filter(c -> c.kind() == Component.Kind.MODULE).collect(Collectors.toMap(Component::name, Component::dependsOn));

        assertEquals(Map.of("web", List.of("kit"), "kit", List.of(), "score", List.of("common"), "common", List.of()), needs);
    }

    private void file(String path, String text) throws Exception {
        Files.createDirectories(project.resolve(path).getParent());
        Files.writeString(project.resolve(path), text);
    }
}
