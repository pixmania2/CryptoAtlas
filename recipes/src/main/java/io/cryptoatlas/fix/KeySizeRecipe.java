package io.cryptoatlas.fix;

import io.cryptoatlas.core.model.Finding;
import io.cryptoatlas.fix.Change.CryptoCheck;
import io.cryptoatlas.fix.Change.Kept;
import io.cryptoatlas.fix.Change.Where;
import org.openrewrite.java.tree.Expression;
import org.openrewrite.java.tree.J;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Raises RSA keys that can be broken today to 3072 bits, in Java code and in scripts. */
final class KeySizeRecipe implements Recipe {

    private static final Pattern SCRIPT = Pattern.compile("(rsa:|rsa_keygen_bits:|genrsa\\b.*?\\s|-keysize\\s+|-b\\s+)(\\d{3,4})\\b");

    private final boolean script;

    KeySizeRecipe(boolean script) {
        this.script = script;
    }

    @Override
    public String id() {
        return script ? "script-key-size" : "rsa-key-size";
    }

    @Override
    public String title() {
        return script ? "Make RSA keys of 3072 bits in a script" : "Make RSA keys of 3072 bits";
    }

    @Override
    public boolean covers(Finding f) {
        boolean small = Set.of("RSA", "RSASSA-PKCS1", "RSASSA-PSS").contains(f.algorithm().family())
                && f.algorithm().keyBits() != null && f.algorithm().keyBits() < 2048;
        return small && (script ? f.api().matches("(openssl|keytool|ssh-keygen)\\b.*") : f.api().equals("java.security.KeyPairGenerator.getInstance"));
    }

    @Override
    public Change change(Finding f, Workspace project) throws NotAutomatic {
        String path = f.location().path();
        String old = String.valueOf(f.algorithm().keyBits());
        List<String> caveats = List.of("Only new keys get the new size. Replace the " + old + "-bit keys that are in use, and the certificates made for them.",
                "This makes the key safe against ordinary computers. A quantum computer breaks RSA of any size, so plan a post-quantum algorithm too.",
                "A partner that accepts only " + old + "-bit keys has to change first.");
        List<Kept> kept = List.of(new Kept(path, f.algorithm().displayName().replace(old, "3072"), "No ordinary computer can break it. It still needs a post-quantum successor."));
        String summary = "Makes RSA keys of 3072 bits instead of " + old + ".";
        if (script) {
            String text = project.read(path);
            int number = f.location().line();
            String line = Places.line(text, number);
            Matcher m = SCRIPT.matcher(line);
            if (!m.find() || !m.group(2).equals(old)) {
                throw new NotAutomatic("The key size is not written on " + f.location() + ".");
            }
            String changed = line.substring(0, m.start(2)) + "3072" + line.substring(m.end(2));
            return new Change(summary, Places.files(path, Places.withLine(text, number, changed)), null, kept,
                    List.of(new CryptoCheck(Where.SERVERS, "keys.sh", null, List.of(), Map.of("command.sh", changed.strip() + "\n"))), caveats);
        }
        JavaSource java = JavaSource.read(project, path);
        List<J.Literal> sizes = List.of();
        for (J.MethodDeclaration method : java.find(J.MethodDeclaration.class, m -> true)) {
            List<J.MethodInvocation> made = Places.near(java, f.location().line(), JavaSource.find(method, J.MethodInvocation.class, m -> m.getSimpleName().equals("getInstance")));
            if (!made.isEmpty()) {
                sizes = JavaSource.find(method, J.MethodInvocation.class, m -> m.getSimpleName().equals("initialize")).stream()
                        .map(m -> m.getArguments().getFirst()).filter(a -> literal(a, old)).map(J.Literal.class::cast).toList();
            }
        }
        if (sizes.size() != 1) {
            throw new NotAutomatic("The key size " + old + " is not written next to the key generator at " + f.location() + ".");
        }
        String text = java.with(sizes, n -> ((J.Literal) n).withValue(3072).withValueSource("3072"));
        return new Change(summary, Places.files(path, text), null, kept,
                List.of(new CryptoCheck(Where.PROJECT, "RsaCheck.java", project.module(path), Places.methods(f, project), Map.of())), caveats);
    }

    private static boolean literal(Expression e, String value) {
        return e instanceof J.Literal l && value.equals(String.valueOf(l.getValue()));
    }
}
