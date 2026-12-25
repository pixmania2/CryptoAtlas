package io.cryptoatlas.collector.script;

import org.treesitter.TSLanguage;
import org.treesitter.TSNode;
import org.treesitter.TSParser;
import org.treesitter.TSTree;
import org.treesitter.TreeSitterJavascript;
import org.treesitter.TreeSitterPython;
import org.treesitter.TreeSitterTsx;
import org.treesitter.TreeSitterTypescript;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;

/**
 * The Tree-sitter parsers. They are small native libraries, so a system they were not built for has none of them, and a
 * scan there says that it did not read these languages.
 */
final class Parsers implements AutoCloseable {

    enum Grammar {
        JAVASCRIPT("javascript", TreeSitterJavascript::new),
        TYPESCRIPT("typescript", TreeSitterTypescript::new),
        TSX("tsx", TreeSitterTsx::new),
        PYTHON("python", TreeSitterPython::new);

        final String library;
        final Supplier<TSLanguage> language;

        Grammar(String library, Supplier<TSLanguage> language) {
            this.library = library;
            this.language = language;
        }
    }

    /** A file nested deeper than this was written by a program, and following it could exhaust the stack. */
    private static final int MAX_DEPTH = 400;

    /** @param broken whether parts of the file did not follow the grammar */
    record Parsed(Node root, boolean broken) {
    }

    private static String unavailable;
    private static boolean loaded;

    private final Map<Grammar, TSParser> parsers = new EnumMap<>(Grammar.class);

    /** Loads the native libraries. Returns null, or why this system cannot. */
    static synchronized String load() {
        if (!loaded) {
            loaded = true;
            try {
                unpack();
                try (Parsers probe = new Parsers()) {
                    probe.parse(Grammar.JAVASCRIPT, "a()");
                }
            } catch (IOException | RuntimeException | LinkageError e) {
                unavailable = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            }
        }
        return unavailable;
    }

    /**
     * Puts the libraries in one lasting folder. Left alone, the binding writes a new copy to the temporary folder on
     * every run, which Windows cannot delete again while it is in use.
     */
    private static void unpack() throws IOException {
        String os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
        String arch = System.getProperty("os.arch").toLowerCase(Locale.ROOT);
        String cpu = arch.equals("amd64") || arch.equals("x86_64") ? "x86_64" : arch.equals("aarch64") ? "aarch64" : arch;
        String system = os.contains("windows") ? "windows" : os.contains("mac") ? "macos" : "linux-gnu";
        String ending = os.contains("windows") ? "dll" : os.contains("mac") ? "dylib" : "so";
        String home = System.getProperty("atlas.home"); // the server tells its workers when it keeps its files elsewhere
        Path folder = (home == null ? Path.of(System.getProperty("user.home"), ".crypto-atlas") : Path.of(home)).resolve("parsers");
        Files.createDirectories(folder);
        List<String> names = new ArrayList<>(List.of("tree-sitter"));
        for (Grammar g : Grammar.values()) {
            names.add("tree-sitter-" + g.library);
        }
        for (String name : names) {
            String file = cpu + "-" + system + "-" + name + "." + ending;
            byte[] wanted;
            try (InputStream in = TSParser.class.getClassLoader().getResourceAsStream("lib/" + file)) {
                if (in == null) {
                    throw new IOException("there is no parser for " + os + " on " + arch);
                }
                wanted = in.readAllBytes();
            }
            Path place = folder.resolve(file);
            if (Files.exists(place) && Arrays.equals(Files.readAllBytes(place), wanted)) {
                continue;
            }
            Path fresh = Files.createTempFile(folder, name, ".new");
            Files.write(fresh, wanted);
            try {
                Files.move(fresh, place, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException e) {
                Files.deleteIfExists(fresh); // another scan holds the old one open
                throw e;
            }
        }
        System.setProperty("tree-sitter-lib", folder.toString());
    }

    Parsed parse(Grammar grammar, String text) {
        TSParser parser = parsers.computeIfAbsent(grammar, g -> {
            TSParser p = new TSParser();
            if (!p.setLanguage(g.language.get())) {
                throw new IllegalStateException("The parser does not accept the grammar for " + g.library);
            }
            return p;
        });
        try (TSTree tree = parser.parseString(null, text)) {
            TSNode root = tree.getRootNode();
            return new Parsed(new Copy(root, text.getBytes(StandardCharsets.UTF_8)).root, root.hasError());
        }
    }

    /**
     * Copies one tree. The questions to the native side take most of the time, so it asks for as little as it can. It
     * extends the binding's parser to reach the plain questions, without the check for an empty node before each.
     */
    private static final class Copy extends TSParser {
        final Node root;
        private final long cursor;
        private final byte[] bytes;
        private final int[] lines;
        /** Names by the number that the grammar gives them. */
        private final Map<Integer, Kind> kinds = new HashMap<>();
        private final Map<Integer, String> fields = new HashMap<>();

        private record Kind(String name, boolean named) {
        }

        Copy(TSNode top, byte[] bytes) {
            this.bytes = bytes;
            this.lines = lines(bytes);
            this.cursor = ts_tree_cursor_new(top);
            try {
                root = node(top, kind(top), 0, 0);
            } finally {
                ts_tree_cursor_delete(cursor);
                close();
            }
        }

        private static int[] lines(byte[] bytes) {
            int[] starts = new int[1024];
            int count = 1;
            for (int i = 0; i < bytes.length; i++) {
                if (bytes[i] == '\n') {
                    if (count == starts.length) {
                        starts = Arrays.copyOf(starts, count * 2);
                    }
                    starts[count++] = i + 1;
                }
            }
            return Arrays.copyOf(starts, count);
        }

        private Node node(TSNode here, Kind kind, int field, int depth) {
            if (depth > MAX_DEPTH) {
                throw new IllegalArgumentException("nested too deeply");
            }
            List<Node> children = List.of();
            if (ts_tree_cursor_goto_first_child(cursor)) {
                children = new ArrayList<>(4);
                do {
                    TSNode next = ts_tree_cursor_current_node(cursor);
                    Kind its = kind(next);
                    int role = ts_tree_cursor_current_field_id(cursor);
                    if (its.named ? !its.name.equals("comment") : role != 0 || its.name.equals("default")) {
                        children.add(node(next, its, role, depth + 1));
                    }
                } while (ts_tree_cursor_goto_next_sibling(cursor));
                ts_tree_cursor_goto_parent(cursor);
            }
            int start = ts_node_start_byte(here);
            int line = Arrays.binarySearch(lines, start);
            return new Node(kind.name, field == 0 ? null : fields.computeIfAbsent(field, f -> ts_tree_cursor_current_field_name(cursor).intern()),
                    bytes, start, ts_node_end_byte(here), line >= 0 ? line + 1 : -line - 1, children);
        }

        private Kind kind(TSNode n) {
            return kinds.computeIfAbsent(ts_node_symbol(n), s -> new Kind(ts_node_type(n).intern(), ts_node_is_named(n)));
        }
    }

    @Override
    public void close() {
        parsers.values().forEach(TSParser::close);
    }
}
