package io.cryptoatlas.collector.config;

import io.cryptoatlas.collector.Estate;
import io.cryptoatlas.collector.TestFiles;
import io.cryptoatlas.collector.config.KeyFiles.Contents;
import io.cryptoatlas.collector.config.SettingRules.Match;
import io.cryptoatlas.core.algorithm.Algorithm;
import io.cryptoatlas.core.algorithm.AlgorithmNames;
import io.cryptoatlas.core.algorithm.Primitive;
import io.cryptoatlas.core.model.CodeContext;
import io.cryptoatlas.core.model.Evidence;
import io.cryptoatlas.core.model.EvidenceLevel;
import io.cryptoatlas.core.model.Finding;
import io.cryptoatlas.core.model.Location;
import io.cryptoatlas.core.model.Resolution;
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
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Finds cryptography in settings, certificates, keys, key stores, web server and SSH configuration, and scripts. */
public final class ConfigCollector {

    public record Result(List<Finding> findings, int files, List<String> notes) {
    }

    private static final long MAX_SIZE = 5_000_000;
    private static final Set<String> SKIPPED = Set.of(".git", "target", "node_modules", ".gradle", ".idea", "atlas-out", "dist");
    private static final Pattern NGINX = Pattern.compile(
            "(?:^|[{;])\\s*((?:proxy_|grpc_)?ssl_(?:protocols|ciphers|ecdh_curve|conf_command))\\s+([^;#]+);", Pattern.MULTILINE);
    private static final Pattern APACHE = Pattern.compile(
            "^\\s*(SSL(?:Proxy)?(?:Protocol|CipherSuite)|SSLOpenSSLConfCmd)[ \\t]+((?:[^\\n\\\\]|\\\\\\n)+)", Pattern.MULTILINE | Pattern.CASE_INSENSITIVE);
    private static final Pattern SSH = Pattern.compile(
            "^\\s*(KexAlgorithms|Ciphers|MACs|HostKeyAlgorithms|PubkeyAccepted(?:Algorithms|KeyTypes)|CASignatureAlgorithms)[\\s=]+(\\S+)",
            Pattern.MULTILINE | Pattern.CASE_INSENSITIVE);
    private static final Pattern ENVIRONMENT = Pattern.compile("^\\s*(?:export\\s+|ENV\\s+|ARG\\s+)?([A-Z][A-Z0-9_]+)[= ]\\s*(\"[^\"]*\"|'[^']*'|\\S+)", Pattern.MULTILINE);

    /** A line of any other .conf file, such as those of PostgreSQL, MySQL and Redis. */
    private static final Pattern PLAIN = Pattern.compile("^[ \\t]*([A-Za-z][\\w.-]*)(?:[ \\t]*=[ \\t]*|[ \\t]+)([^\\s#;][^\\n#;]*)", Pattern.MULTILINE);
    private static final Pattern FLAG = Pattern.compile("--([\\w.-]*(?:tls|ssl|cipher|digest)[\\w.-]*)[= ]([^\\s\"']+)");
    private static final Pattern STORE_PASSWORD = Pattern.compile("-(?:store|key|srcstore|deststore)pass(?:word)?\\s+([^\\s\"'$]+)");

    private final List<Finding> findings = new ArrayList<>();
    private final Map<String, Integer> repeats = new HashMap<>();
    private final Set<String> passwords = new LinkedHashSet<>();
    private final List<Path> stores = new ArrayList<>();
    private final List<String> notes = new ArrayList<>();
    private final List<String> templates = new ArrayList<>();
    private int files;
    private Path root;

    public Result scan(Path folder) throws IOException {
        root = folder.toAbsolutePath().normalize();
        Estate estate = Estate.read(root);
        List<Path> found = new ArrayList<>();
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                if (estate.excludes(root.relativize(dir)) || isGradleOutput(dir)) {
                    return FileVisitResult.SKIP_SUBTREE;
                }
                boolean skip = !dir.equals(root) && SKIPPED.contains(dir.getFileName().toString());
                return skip ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                if (estate.excludes(root.relativize(file))) {
                    return FileVisitResult.CONTINUE;
                }
                if (attrs.isRegularFile() && attrs.size() <= MAX_SIZE) {
                    found.add(file);
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path file, IOException e) {
                return FileVisitResult.CONTINUE;
            }
        });
        found.sort(null);
        for (Path file : found) {
            read(file);
        }
        List<String> locked = new ArrayList<>();
        for (Path store : stores) { // after every settings file, because those can hold the password
            String path = relative(store);
            Contents contents = KeyFiles.keyStore(Files.readAllBytes(store), passwords);
            if (KeyFiles.LOCKED.equals(contents.problem())) {
                locked.add(path);
            } else {
                contents(contents, path, 0);
            }
        }
        if (!locked.isEmpty()) {
            notes.add(locked.size() + (locked.size() == 1 ? " key store is" : " key stores are")
                    + " locked with a password not found in the settings: " + String.join(", ", locked.subList(0, Math.min(3, locked.size())))
                    + (locked.size() > 3 ? " and " + (locked.size() - 3) + " more" : ""));
        }
        if (!templates.isEmpty()) {
            notes.add((templates.size() == 1 ? templates.getFirst() + " is a template, so its settings were"
                    : templates.size() + " files are templates, such as " + templates.getFirst() + ", so their settings were") + " not read");
        }
        return new Result(findings, files, notes);
    }

    /** Many projects keep Dockerfiles and scripts in a folder named build, so the name alone does not decide. */
    private static boolean isGradleOutput(Path dir) {
        return dir.endsWith("build") && (Files.isDirectory(dir.resolve("classes")) || Files.isDirectory(dir.resolve("tmp"))
                || Files.exists(dir.resolveSibling("build.gradle")) || Files.exists(dir.resolveSibling("build.gradle.kts")));
    }

    private String relative(Path file) {
        return root.relativize(file).toString().replace('\\', '/');
    }

    private void read(Path file) throws IOException {
        String path = relative(file);
        String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
        String extension = name.substring(name.lastIndexOf('.') + 1);
        switch (extension) {
            case "jks", "p12", "pfx", "keystore", "truststore", "jceks", "pkcs12" -> {
                stores.add(file);
                files++;
                return;
            }
            case "bcfks", "bks" -> {
                notes.add(path + " is a BouncyCastle key store, which this version does not open");
                return;
            }
            case "der", "cer", "crt", "pem", "key", "pub", "csr", "p7b" -> {
                byte[] bytes = Files.readAllBytes(file);
                String text = new String(bytes, StandardCharsets.ISO_8859_1);
                files++;
                if (text.contains("-----BEGIN")) {
                    contents(KeyFiles.pem(text), path, 0);
                } else if (extension.equals("pub")) {
                    contents(Contents.of(KeyFiles.sshPublicKeys(text)), path, 0);
                } else if (!extension.equals("key")) {
                    contents(KeyFiles.certificates(bytes), path, 0);
                }
                return;
            }
            default -> {
            }
        }
        if (kind(name) != null || name.matches("id_(rsa|dsa|ecdsa|ed25519)|authorized_keys|known_hosts")) {
            files++;
            text(new String(Files.readAllBytes(file), StandardCharsets.UTF_8), name, path, 0);
        }
    }

    private static String kind(String name) {
        if (name.endsWith(".yml") || name.endsWith(".yaml")) {
            return "yaml";
        }
        if (name.endsWith(".properties") || name.equals("java.security")) {
            return "properties";
        }
        if (name.startsWith("dockerfile") || name.endsWith(".dockerfile") || name.startsWith("containerfile") || name.endsWith(".sh")
                || name.endsWith(".env") || name.equals("makefile")) {
            return "script";
        }
        return name.endsWith(".conf") || name.endsWith(".cnf") || name.matches("sshd?_config(\\..*)?") || name.endsWith(".vhost")
                ? "conf" : null;
    }

    /** Reads one file, or one file inside a Kubernetes ConfigMap. {@code offset} is the number of lines before it. */
    private void text(String text, String name, String path, int offset) {
        if (text.contains("-----BEGIN")) {
            contents(KeyFiles.pem(text), path, offset);
        }
        if (name.equals("authorized_keys") || name.equals("known_hosts")) {
            contents(Contents.of(KeyFiles.sshPublicKeys(text)), path, offset);
        }
        String kind = kind(name);
        switch (kind) {
            case "yaml" -> yaml(text, path, offset);
            case "properties" -> properties(text, path, offset);
            case "script" -> {
                script(text, path, offset);
                Matcher m = ENVIRONMENT.matcher(text);
                while (m.find()) {
                    setting(m.group(1), m.group(2), path, offset + lineAt(text, m.start(1)));
                }
            }
            case "conf" -> {
                directives(NGINX, text, path, offset);
                directives(APACHE, text, path, offset);
                directives(SSH, text, path, offset);
                Matcher m = PLAIN.matcher(text);
                while (m.find()) {
                    if (!NGINX.matcher(m.group()).find() && !APACHE.matcher(m.group()).find() && !SSH.matcher(m.group()).find()) {
                        setting(m.group(1), m.group(2), path, offset + lineAt(text, m.start(1)));
                    }
                }
            }
            case null, default -> {
            }
        }
    }

    private static int lineAt(String text, int position) {
        return 1 + (int) text.substring(0, position).chars().filter(c -> c == '\n').count();
    }

    // ---------------------------------------------------------------- settings

    private void directives(Pattern pattern, String text, String path, int offset) {
        Matcher m = pattern.matcher(text);
        while (m.find()) {
            String key = m.group(1);
            String value = m.group(2).strip().replaceAll("[\"']", "").replace("\\\n", " ");
            int line = offset + lineAt(text, m.start(1));
            String lower = key.toLowerCase(Locale.ROOT);
            List<Match> matches;
            if (lower.endsWith("conf_command") || lower.equals("sslopensslconfcmd")) { // carries an OpenSSL setting of its own
                String[] inner = value.split("\\s+", 2);
                matches = inner.length < 2 ? List.of() : SettingRules.read(inner[0], inner[1]);
            } else if (pattern == SSH) {
                matches = SettingRules.ssh(value);
            } else if (lower.contains("cipher")) {
                matches = SettingRules.suites(value);
                if (Pattern.compile("(?:^|[:, ])(HIGH|MEDIUM|LOW|DEFAULT|ALL|EECDH|EDH|kRSA|aRSA|AESGCM)\\b").matcher(value).find()) {
                    notes.add(path + ":" + line + " uses a cipher group such as HIGH, whose members depend on the OpenSSL version");
                }
            } else if (lower.contains("curve")) {
                matches = SettingRules.read("curve", value);
            } else {
                // Apache writes "all -SSLv3 -TLSv1", where a minus takes a version away.
                matches = SettingRules.read("protocol", value.replaceAll("-\\S+", "").replace("+", ""));
            }
            report(key, matches, path, line);
        }
    }

    private void setting(String key, String value, String path, int line) {
        if (key.toLowerCase(Locale.ROOT).matches(".*(password|passwd|secret|passphrase|storepass|_pw)$")) {
            Matcher m = Pattern.compile("\\$\\{[^:}]+:([^}]+)}").matcher(value.strip());
            passwords.add(m.matches() ? m.group(1) : value.strip().replaceAll("^[\"']|[\"']$", ""));
            return;
        }
        report(key, SettingRules.read(key, value), path, line);
    }

    private void properties(String text, String path, int offset) {
        List<String> lines = text.lines().toList();
        for (int i = 0; i < lines.size(); i++) {
            int start = i;
            String line = lines.get(i).strip();
            while (line.endsWith("\\") && i + 1 < lines.size()) {
                line = line.substring(0, line.length() - 1) + lines.get(++i).strip();
            }
            int split = line.indexOf('=') >= 0 ? line.indexOf('=') : line.indexOf(':');
            if (split > 0 && line.charAt(0) != '#' && line.charAt(0) != '!') {
                setting(line.substring(0, split).strip(), line.substring(split + 1), path, offset + start + 1);
            }
        }
    }

    private void script(String text, String path, int offset) {
        Matcher password = STORE_PASSWORD.matcher(text);
        while (password.find()) {
            passwords.add(password.group(1));
        }
        flags(text, path, offset);
        for (Commands.Use use : Commands.read(text)) {
            report(use.api(), List.of(use.match()), path, offset + use.line());
        }
    }

    private void flags(String text, String path, int offset) {
        Matcher flag = FLAG.matcher(text);
        while (flag.find()) {
            int start = text.lastIndexOf('\n', flag.start()) + 1;
            if (!text.substring(start, flag.start()).stripLeading().startsWith("#")) {
                setting(flag.group(1), flag.group(2), path, offset + lineAt(text, flag.start()));
            }
        }
    }

    private void yaml(String text, String path, int offset) {
        try {
            for (Node document : new Yaml(new SafeConstructor(new LoaderOptions())).composeAll(new StringReader(text))) {
                String kind = scalar(document, "kind");
                walk(document, "", kind == null ? "" : kind, path, offset);
            }
        } catch (YAMLException e) {
            if (!text.contains("{{")) {
                notes.add(path + " is not valid YAML, so its settings were not read");
            } else {
                templates.add(path);
            }
        }
    }

    private static Node child(Node node, String key) {
        if (node instanceof MappingNode map) {
            for (NodeTuple entry : map.getValue()) {
                if (entry.getKeyNode() instanceof ScalarNode k && k.getValue().equals(key)) {
                    return entry.getValueNode();
                }
            }
        }
        return null;
    }

    private static String scalar(Node node, String key) {
        return child(node, key) instanceof ScalarNode s ? s.getValue() : null;
    }

    private void walk(Node node, String prefix, String kind, String path, int offset) {
        switch (node) {
            case MappingNode map -> {
                if (!prefix.isEmpty() && scalar(map, "kind") != null && scalar(map, "apiVersion") != null) {
                    walk(map, "", scalar(map, "kind"), path, offset); // one resource inside a List
                    return;
                }
                String name = scalar(map, "name");
                if (name != null && child(map, "value") instanceof ScalarNode value) { // a container's environment variable
                    setting(name, value.getValue(), path, offset + line(value));
                    script(value.getValue(), path, offset + line(value) - 1);
                }
                if (kind.equals("Certificate") && prefix.equals("spec") && child(map, "privateKey") instanceof MappingNode key) {
                    certificateRequest(key, path, offset);
                }
                for (NodeTuple entry : map.getValue()) {
                    if (entry.getKeyNode() instanceof ScalarNode key) {
                        walk(entry.getValueNode(), prefix.isEmpty() ? key.getValue() : prefix + "." + key.getValue(), kind, path, offset);
                    }
                }
            }
            case SequenceNode list -> {
                for (int i = 0; i < list.getValue().size(); i++) {
                    // Docker Compose writes environment variables as "- NAME=value".
                    if (list.getValue().get(i) instanceof ScalarNode entry && entry.getValue().matches("[A-Z][A-Z0-9_]+=.*")) {
                        int split = entry.getValue().indexOf('=');
                        value(new ScalarNode(entry.getTag(), entry.getValue().substring(split + 1), entry.getStartMark(), entry.getEndMark(),
                                entry.getScalarStyle()), entry.getValue().substring(0, split), kind, path, offset);
                        continue;
                    }
                    walk(list.getValue().get(i), prefix + "[" + i + "]", kind, path, offset);
                }
            }
            case ScalarNode scalar -> value(scalar, prefix, kind, path, offset);
            default -> {
            }
        }
    }

    private void value(ScalarNode scalar, String key, String kind, String path, int offset) {
        String text = scalar.getValue();
        int line = offset + line(scalar);
        if (kind.equals("Secret") && key.startsWith("data.")) {
            try {
                String decoded = new String(Base64.getMimeDecoder().decode(text), StandardCharsets.ISO_8859_1);
                if (decoded.contains("-----BEGIN")) {
                    KeyFiles.pem(decoded).entries().forEach(e -> entry(e, path, line));
                }
            } catch (IllegalArgumentException e) {
                notes.add(path + ":" + line + " holds a secret that is not valid base64");
            }
            return;
        }
        if (kind.equals("Certificate") && key.startsWith("spec.privateKey")) {
            return; // read as one key, above
        }
        if (text.contains("\n")) { // a file kept inside the YAML, such as nginx.conf in a ConfigMap
            String file = key.substring(key.startsWith("data.") ? 5 : 0).toLowerCase(Locale.ROOT);
            if (kind(file) != null && !kind(file).equals("yaml") || kind(file) != null && key.startsWith("data.")) {
                text(text, file, path, line);
            } else {
                contents(KeyFiles.pem(text), path, line);
                script(text, path, line);
            }
            return;
        }
        setting(key, text, path, line);
        if (text.startsWith("--")) {
            flags(text, path, line - 1);
        } else if (text.contains("openssl ") || text.contains("keytool ") || text.contains("-D")) {
            script(text, path, line - 1);
        }
    }

    private static int line(Node node) {
        return node.getStartMark().getLine() + 1;
    }

    /** The key that cert-manager will create. */
    private void certificateRequest(MappingNode key, String path, int offset) {
        String type = scalar(key, "algorithm");
        String size = scalar(key, "size");
        Algorithm a = AlgorithmNames.keyPair(type == null || type.equals("RSA") ? "RSA" : type.equals("ECDSA") ? "EC" : type);
        if (a.family().equals("RSA")) {
            a = a.withKeyBits(size == null ? 2048 : Integer.valueOf(size));
        } else if (a.family().equals("EC")) {
            a = a.withCurve("P-" + (size == null ? "256" : size)).withKeyBits(size == null ? 256 : Integer.valueOf(size));
        }
        report("spec.privateKey", List.of(new Match("key", a.displayName(), a)), path, offset + line(key));
    }

    // ---------------------------------------------------------------- findings

    private void contents(Contents contents, String path, int offset) {
        if (contents.problem() != null) {
            notes.add(path + " holds " + contents.problem());
        }
        contents.entries().forEach(e -> entry(e, path, offset + e.line()));
    }

    private void entry(KeyFiles.Entry e, String path, int line) {
        boolean unknown = e.algorithm().primitive() == Primitive.UNKNOWN;
        Finding f = finding("key-file", e.what(), e.algorithm(), unknown ? null : e.algorithm().displayName(),
                unknown ? Resolution.UNRESOLVED : Resolution.RESOLVED, path, line);
        List<Evidence> proof = List.of(new Evidence(EvidenceLevel.CONFIGURED, Evidence.withPublicKey(Evidence.withValidUntil(e.what(), e.validUntil()), e.fingerprint()), f.location()));
        // A key inside a YAML file is met twice: in the file's text, and in the value that holds it.
        if (findings.stream().noneMatch(o -> o.location().equals(f.location()) && o.algorithm().equals(f.algorithm()) && o.proof().equals(proof))) {
            findings.add(f.withProof(proof));
        }
    }

    private void report(String key, List<Match> matches, String path, int line) {
        for (Match m : matches) {
            Finding f = finding("setting-" + m.kind(), key, m.algorithm(), m.raw(), Resolution.RESOLVED, path, line);
            boolean repeated = findings.stream().anyMatch(o -> o.location().equals(f.location()) && o.algorithm().equals(f.algorithm()));
            if (!repeated) {
                findings.add(f.withProof(List.of(new Evidence(EvidenceLevel.CONFIGURED, key + " is set to " + m.raw(), f.location()))));
            }
        }
    }

    private Finding finding(String rule, String api, Algorithm a, String raw, Resolution resolution, String path, int line) {
        Location location = new Location(path, line, api);
        int repeat = repeats.merge(path + api + raw, 1, Integer::sum);
        return new Finding(Finding.identity(location, rule, raw, repeat), rule, api, a, raw, resolution, EvidenceLevel.CONFIGURED,
                TestFiles.contains(path) ? CodeContext.TEST : CodeContext.PRODUCTION, location, true, List.of());
    }
}
