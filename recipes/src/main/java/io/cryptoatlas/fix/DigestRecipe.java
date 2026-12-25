package io.cryptoatlas.fix;

import io.cryptoatlas.core.model.Finding;
import io.cryptoatlas.core.model.Location;
import io.cryptoatlas.fix.Change.CryptoCheck;
import io.cryptoatlas.fix.Change.Where;
import org.openrewrite.java.tree.J;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Replaces MD5 and SHA-1 by SHA-256, in the Java platform's API and in three common libraries. */
final class DigestRecipe implements Recipe {

    enum Library {
        JAVA("java-digest", "", "java.security.MessageDigest.getInstance"),
        CODEC("codec-digest", " in Commons Codec", "org.apache.commons.codec.digest.DigestUtils."),
        GUAVA("guava-digest", " in Guava", "com.google.common.hash.Hashing."),
        BOUNCY_CASTLE("bouncycastle-digest", " in Bouncy Castle", "new org.bouncycastle.crypto.digests.");

        private final String id;
        private final String where;
        private final String api;

        Library(String id, String where, String api) {
            this.id = id;
            this.where = where;
            this.api = api;
        }
    }

    private static final Set<String> OLD = Set.of("MD2", "MD4", "MD5", "SHA-1");
    private static final Map<String, String> CODEC = Map.ofEntries(Map.entry("md2", "sha256"), Map.entry("md5", "sha256"),
            Map.entry("sha", "sha256"), Map.entry("sha1", "sha256"), Map.entry("md2Hex", "sha256Hex"), Map.entry("md5Hex", "sha256Hex"),
            Map.entry("shaHex", "sha256Hex"), Map.entry("sha1Hex", "sha256Hex"), Map.entry("getMd2Digest", "getSha256Digest"),
            Map.entry("getMd5Digest", "getSha256Digest"), Map.entry("getShaDigest", "getSha256Digest"), Map.entry("getSha1Digest", "getSha256Digest"));

    /** Text that shows that a standard or another program fixes the algorithm. */
    private static final Map<String, String> FIXED = Map.of(
            "258EAFA5-E914-47DA-95CA-C5AB0DC85B11", "the WebSocket standard needs SHA-1 for its handshake",
            "Content-MD5", "the Content-MD5 header always holds an MD5 value",
            "nameUUIDFromBytes", "version 3 identifiers are defined with MD5",
            "gravatar", "Gravatar addresses are defined by their hash",
            "pwnedpasswords", "the Pwned Passwords service is asked with SHA-1",
            "Digest realm", "HTTP digest login agrees on MD5 with the browser",
            "mysql_native_password", "the MySQL login is defined with SHA-1",
            "x5t", "the x5t field of a token is defined as SHA-1");

    /** Names in the code around a hash that show what it is for. */
    private static final List<Map.Entry<Pattern, String>> AGREED = List.of(
            Map.entry(Pattern.compile("((?<![A-Za-z])s|(?<![A-Z])S)ign(ature|atures|er|ing|ed)?(?![a-z])|SIGNATURE"), "a signature that someone else checks"),
            Map.entry(Pattern.compile("(?i)password|passwd|passphrase|credential"), "a stored or sent password"),
            Map.entry(Pattern.compile("SecretKeySpec|IvParameterSpec|DESKeySpec|\\bCipher\\b"), "a key, and data made with the old key would be lost"));

    private final Library library;

    DigestRecipe(Library library) {
        this.library = library;
    }

    @Override
    public String id() {
        return library.id;
    }

    @Override
    public String title() {
        return "Replace an old hash by SHA-256" + library.where;
    }

    @Override
    public boolean covers(Finding f) {
        if (!OLD.contains(f.algorithm().family()) || f.rawValue() == null || !f.api().startsWith(library.api)) {
            return false;
        }
        String name = f.api().substring(library.api.length());
        return switch (library) {
            case JAVA -> name.isEmpty();
            case CODEC -> CODEC.containsKey(name);
            case GUAVA -> name.equals("md5") || name.equals("sha1");
            case BOUNCY_CASTLE -> name.endsWith("Digest");
        };
    }

    @Override
    public Change change(Finding f, Workspace project) throws NotAutomatic {
        String path = f.location().path();
        for (String file : new LinkedHashSet<>(List.of(path, Places.origin(f).path()))) {
            String text = project.read(file);
            for (Map.Entry<String, String> fixed : FIXED.entrySet()) {
                if (text.contains(fixed.getKey())) {
                    throw new NotAutomatic("This hash is probably fixed by a standard: " + file + " mentions " + fixed.getKey() + ", and " + fixed.getValue() + ".");
                }
            }
        }
        depended(f, project);
        String name = f.api().substring(library.api.length());
        List<String> arguments = new ArrayList<>(List.of(library.name(), library == Library.CODEC ? CODEC.get(name) : ""));
        arguments.addAll(Places.methods(f, project));
        Map<String, String> files = switch (library) {
            case JAVA -> Places.replaceValue(f, project, "SHA-256");
            case CODEC -> Places.files(path, renamed(f, project, name, CODEC.get(name)));
            case GUAVA -> Places.files(path, renamed(f, project, name, "sha256"));
            case BOUNCY_CASTLE -> Places.files(path, retyped(project, path, name));
        };
        String changed = files.keySet().iterator().next();
        int old = f.algorithm().family().equals("SHA-1") ? 20 : 16;
        return new Change("Hashes with SHA-256 instead of " + f.algorithm().displayName() + ".", files, null, List.of(),
                List.of(new CryptoCheck(Where.PROJECT, "DigestCheck.java", project.module(library == Library.JAVA && changed.endsWith(".java") ? changed : path),
                        arguments, Map.of())),
                List.of("A SHA-256 value is longer: 32 bytes instead of " + old + ", or 64 characters instead of " + old * 2 + " in hexadecimal. Check database columns and file formats that hold it.",
                        "Hashes that were stored before the change no longer match new ones. If they are compared, calculate them again or keep both for a while.",
                        "If another program calculates the same hash, it has to change at the same time."));
    }

    /**
     * Refuses places where the hash is plainly part of an agreement with someone: its name promises one algorithm, or it
     * makes a signature, a password or a key. Tests of the project alone would not always notice such a mistake.
     */
    private static void depended(Finding f, Workspace project) throws NotAutomatic {
        Pattern old = Pattern.compile(f.algorithm().family().equals("SHA-1")
                ? "(?i:SHA-?_?1)(?!\\d)|SHA(?![-_]?\\d)|Sha(?![a-z\\d])|(?<![A-Za-z])sha(?![a-z\\d])" : "(?i:" + f.algorithm().family() + ")");
        Set<Location> places = new LinkedHashSet<>();
        places.add(f.location());
        f.trail().forEach(s -> places.add(s.location()));
        for (Location place : places) {
            if (!place.path().endsWith(".java")) {
                continue;
            }
            if (old.matcher(place.symbol()).find()) {
                throw new NotAutomatic(place.symbol() + " has the name of the old hash, so its callers expect exactly that one. Give them a new method and move them to it one by one.");
            }
            JavaSource java = JavaSource.read(project, place.path());
            for (J.VariableDeclarations.NamedVariable v : java.find(J.VariableDeclarations.NamedVariable.class,
                    v -> java.line(v) == place.line() && v.getInitializer() instanceof J.Literal && old.matcher(v.getSimpleName()).find())) {
                throw new NotAutomatic("The constant " + v.getSimpleName() + " in " + place + " has the name of the old hash. Its users have to choose another constant.");
            }
            Set<String> words = new LinkedHashSet<>(List.of(place.symbol()));
            for (J.MethodDeclaration m : java.find(J.MethodDeclaration.class, m -> true)) {
                if (!JavaSource.find(m, J.class, n -> java.line(n) == place.line()).isEmpty()) {
                    JavaSource.find(m, J.Identifier.class, i -> true).forEach(i -> words.add(i.getSimpleName()));
                }
            }
            for (Map.Entry<Pattern, String> use : AGREED) {
                String word = words.stream().filter(w -> use.getKey().matcher(w).find()).findFirst().orElse(null);
                if (word != null) {
                    throw new NotAutomatic("This hash is probably part of " + use.getValue() + ", because the code around " + place + " mentions " + word + ".");
                }
            }
        }
    }

    private static String renamed(Finding f, Workspace project, String from, String to) throws NotAutomatic {
        JavaSource java = JavaSource.read(project, f.location().path());
        List<J.MethodInvocation> calls = Places.near(java, f.location().line(),
                java.find(J.MethodInvocation.class, m -> m.getSimpleName().equals(from)));
        if (calls.isEmpty()) {
            throw new NotAutomatic("The call to " + from + " was not found at " + f.location() + ".");
        }
        if (calls.stream().anyMatch(c -> c.getSelect() == null)) {
            throw new NotAutomatic("The call to " + from + " uses a static import, which other calls in the file may share.");
        }
        return java.with(calls, n -> {
            J.MethodInvocation call = (J.MethodInvocation) n;
            return call.withName(call.getName().withSimpleName(to));
        });
    }

    private static String retyped(Workspace project, String path, String type) throws NotAutomatic {
        JavaSource java = JavaSource.read(project, path);
        List<J.Identifier> names = java.find(J.Identifier.class, i -> i.getSimpleName().equals(type));
        String text = java.with(names, n -> ((J.Identifier) n).withSimpleName("SHA256Digest"));
        String line = "import org.bouncycastle.crypto.digests.SHA256Digest;";
        int first = text.indexOf(line);
        int second = first < 0 ? -1 : text.indexOf(line, first + 1);
        if (second > 0) {
            int end = text.indexOf('\n', second) + 1;
            text = text.substring(0, second) + text.substring(end);
        }
        return text;
    }
}
