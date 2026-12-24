package io.cryptoatlas.collector.java;

import io.cryptoatlas.collector.code.Config;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.YAMLException;
import org.yaml.snakeyaml.nodes.MappingNode;
import org.yaml.snakeyaml.nodes.Node;
import org.yaml.snakeyaml.nodes.NodeTuple;
import org.yaml.snakeyaml.nodes.ScalarNode;
import org.yaml.snakeyaml.nodes.SequenceNode;

import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Reads {@code .properties} and {@code .yml} files so that settings injected into code can be resolved. */
final class SettingsReader {

    private final Config config = new Config();

    Config config() {
        return config;
    }

    void read(Path file, String relativePath) throws IOException {
        String text = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        if (relativePath.endsWith(".properties")) {
            properties(text, relativePath);
        } else {
            yaml(text, relativePath);
        }
    }

    private void properties(String text, String path) {
        List<String> lines = text.lines().toList();
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i).strip();
            int split = line.indexOf('=') >= 0 ? line.indexOf('=') : line.indexOf(':');
            if (split > 0 && line.charAt(0) != '#' && line.charAt(0) != '!') {
                config.add(line.substring(0, split).strip(), new Config.Setting(line.substring(split + 1).strip(), path, i + 1));
            }
        }
    }

    private void yaml(String text, String path) {
        try {
            for (Node document : new Yaml(new SafeConstructor(new LoaderOptions())).composeAll(new StringReader(text))) {
                walk(document, "", path);
            }
        } catch (YAMLException e) {
            // Templates such as Helm charts are not valid YAML. They cannot be Spring settings either.
        }
    }

    private void walk(Node node, String prefix, String path) {
        switch (node) {
            case MappingNode map -> {
                for (NodeTuple entry : map.getValue()) {
                    if (entry.getKeyNode() instanceof ScalarNode key) {
                        walk(entry.getValueNode(), prefix.isEmpty() ? key.getValue() : prefix + "." + key.getValue(), path);
                    }
                }
            }
            case SequenceNode list -> {
                for (int i = 0; i < list.getValue().size(); i++) {
                    walk(list.getValue().get(i), prefix + "[" + i + "]", path);
                }
            }
            case ScalarNode scalar -> config.add(prefix,
                    new Config.Setting(scalar.getValue(), path, scalar.getStartMark().getLine() + 1));
            default -> {
            }
        }
    }
}
