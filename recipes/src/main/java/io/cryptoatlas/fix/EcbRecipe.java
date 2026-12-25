package io.cryptoatlas.fix;

import io.cryptoatlas.core.model.Finding;
import io.cryptoatlas.fix.Change.CryptoCheck;
import io.cryptoatlas.fix.Change.Kept;
import io.cryptoatlas.fix.Change.Where;
import org.openrewrite.Tree;
import org.openrewrite.java.JavaVisitor;
import org.openrewrite.java.tree.Expression;
import org.openrewrite.java.tree.J;
import org.openrewrite.java.tree.Space;
import org.openrewrite.java.tree.Statement;
import org.openrewrite.marker.Markers;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Moves AES in ECB mode to AES-GCM. A small class is added that writes the new format and still reads the old one, so
 * that stored data stays readable.
 */
final class EcbRecipe implements Recipe {

    private static final String HELPER = "AuthenticatedAes";

    /** The three statements that this recipe understands: make a cipher, initialise it, use it once. */
    private record Use(J.VariableDeclarations made, J.MethodInvocation init, J.MethodInvocation done, boolean encrypts) {
    }

    @Override
    public String id() {
        return "aes-ecb";
    }

    @Override
    public String title() {
        return "Encrypt with AES-GCM and keep reading old data";
    }

    @Override
    public boolean covers(Finding f) {
        return f.algorithm().displayName().matches("AES(-\\d+)?-ECB") && f.api().equals("javax.crypto.Cipher.getInstance");
    }

    @Override
    public Change change(Finding f, Workspace project) throws NotAutomatic {
        String path = f.location().path();
        String raw = f.rawValue();
        if (!raw.equalsIgnoreCase("AES") && !raw.equalsIgnoreCase("AES/ECB/PKCS5Padding")) {
            throw new NotAutomatic("AES/ECB without padding is often a building block of another method, such as a key wrap. A person has to decide what it is here.");
        }
        JavaSource java = JavaSource.read(project, path);
        String folder = path.substring(0, path.lastIndexOf('/') + 1);
        if (project.exists(folder + HELPER + ".java")) {
            throw new NotAutomatic("There is already a class named " + HELPER + " next to this one.");
        }
        List<Use> uses = new ArrayList<>();
        List<String> elsewhere = new ArrayList<>();
        for (Finding other : project.findings()) {
            if (covers(other)) {
                if (other.location().path().equals(path)) {
                    uses.add(use(java, other));
                } else {
                    elsewhere.add(other.location().toString());
                }
            }
        }
        if (uses.stream().noneMatch(Use::encrypts) || uses.stream().allMatch(Use::encrypts)) {
            throw new NotAutomatic("Only one side was found in " + path + ". Encryption and decryption have to change together, or the data can no longer be read.");
        }
        String helper = helper(java.packageName(), raw);
        Map<String, String> files = new LinkedHashMap<>();
        files.put(path, rewritten(java, uses));
        files.put(folder + HELPER + ".java", helper);
        String type = (java.packageName().isEmpty() ? "" : java.packageName() + ".") + HELPER;
        List<String> caveats = new ArrayList<>(List.of(
                "Encrypted values become 36 bytes longer. Check database columns and file formats that hold them.",
                "Encrypting the same text twice now gives two different results. Code that looks up or compares encrypted values needs another way.",
                "Old programs cannot read new data, so update every reader before the first writer. If another company makes or reads this data, do not use this change.",
                "Encrypt the stored data again, then delete decryptOld from " + HELPER + ". Until then, someone who can change stored data can still swap in data of the old kind."));
        if (!elsewhere.isEmpty()) {
            caveats.add("AES-ECB is also used in " + String.join(", ", elsewhere) + ". If that code shares data with this class, change it too.");
        }
        return new Change("Encrypts with AES-GCM, which hides patterns and notices changes. Data from before the change can still be read.", files, null,
                List.of(new Kept(folder + HELPER + ".java", "AES-ECB", "It reads data that was encrypted before the change.")),
                List.of(new CryptoCheck(Where.PROJECT, "EcbCheck.java", project.module(path), List.of(type, raw), Map.of())), caveats);
    }

    private static Use use(JavaSource java, Finding f) throws NotAutomatic {
        int line = f.location().line();
        NotAutomatic other = new NotAutomatic("The cipher at " + f.location() + " is not used in the simple way that this recipe knows: make it, initialise it with a key, and call doFinal once.");
        for (J.Block block : java.find(J.Block.class, b -> true)) {
            for (Statement s : block.getStatements()) {
                if (!(s instanceof J.VariableDeclarations made) || made.getVariables().size() != 1
                        || !(made.getVariables().getFirst().getInitializer() instanceof J.MethodInvocation call)
                        || !call.getSimpleName().equals("getInstance") || call.getArguments().size() != 1 || java.line(made) > line || java.line(made) < line - 2) {
                    continue;
                }
                String name = made.getVariables().getFirst().getSimpleName();
                int mentions = JavaSource.find(block, J.Identifier.class, i -> i.getSimpleName().equals(name)).size();
                List<J.MethodInvocation> calls = JavaSource.find(block, J.MethodInvocation.class,
                        m -> m.getSelect() instanceof J.Identifier i && i.getSimpleName().equals(name));
                // The variable itself, init and doFinal: any fourth mention is a use that this recipe does not know.
                if (mentions != 3 || calls.size() != 2) {
                    throw other;
                }
                J.MethodInvocation init = calls.getFirst();
                J.MethodInvocation done = calls.getLast();
                if (!init.getSimpleName().equals("init") || init.getArguments().size() != 2 || !block.getStatements().contains(init)
                        || !done.getSimpleName().equals("doFinal") || done.getArguments().size() != 1 || done.getArguments().getFirst() instanceof J.Empty) {
                    throw other;
                }
                String mode = init.getArguments().getFirst().toString();
                if (!mode.endsWith("ENCRYPT_MODE") && !mode.endsWith("DECRYPT_MODE")) {
                    throw other;
                }
                return new Use(made, init, done, mode.endsWith("ENCRYPT_MODE"));
            }
        }
        throw other;
    }

    private static String rewritten(JavaSource java, List<Use> uses) {
        Map<UUID, Use> done = new LinkedHashMap<>();
        Set<UUID> removed = new HashSet<>();
        for (Use u : uses) {
            done.put(u.done.getId(), u);
            removed.add(u.made.getId());
            removed.add(u.init.getId());
        }
        J.CompilationUnit cu = (J.CompilationUnit) new JavaVisitor<Integer>() {
            @Override
            public J visitBlock(J.Block block, Integer p) {
                List<Statement> kept = new ArrayList<>();
                Space first = null;
                for (Statement s : block.getStatements()) {
                    if (removed.contains(s.getId())) {
                        first = first == null ? s.getPrefix() : first; // the comment above the first statement stays
                    } else {
                        kept.add(first == null ? s : s.withPrefix(first));
                        first = null;
                    }
                }
                return super.visitBlock(kept.size() == block.getStatements().size() ? block : block.withStatements(kept), p);
            }

            @Override
            public J visitMethodInvocation(J.MethodInvocation call, Integer p) {
                Use use = done.get(call.getId());
                if (use == null) {
                    return super.visitMethodInvocation(call, p);
                }
                Expression key = use.init.getArguments().get(1).withPrefix(Space.EMPTY);
                Expression data = call.getArguments().getFirst().withPrefix(Space.SINGLE_SPACE);
                J.Identifier owner = new J.Identifier(Tree.randomId(), call.getSelect().getPrefix(), Markers.EMPTY, List.of(), HELPER, null, null);
                return call.withSelect(owner).withName(call.getName().withSimpleName(use.encrypts ? "encrypt" : "decrypt")).withArguments(List.of(key, data));
            }
        }.visitNonNull(java.tree(), 0);
        String text = cu.printAll();
        String cipher = "import javax.crypto.Cipher;";
        if (text.replace(cipher, "").matches("(?s).*\\bCipher\\b.*")) {
            return text;
        }
        return text.replaceFirst(Pattern.quote(cipher) + "\\r?\\n", "");
    }

    private static String helper(String packageName, String old) {
        return Resources.text("templates/" + HELPER + ".java.txt")
                .replace("//PACKAGE", packageName.isEmpty() ? "" : "package " + packageName + ";").replace("OLD_NAME", old);
    }
}
