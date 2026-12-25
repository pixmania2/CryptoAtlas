package io.cryptoatlas.fix;

import io.cryptoatlas.core.algorithm.ClassicalStatus;
import io.cryptoatlas.core.model.Finding;
import io.cryptoatlas.fix.Change.CryptoCheck;
import io.cryptoatlas.fix.Change.Kept;
import io.cryptoatlas.fix.Change.Where;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Removes weak algorithms from the settings of an SSH server and makes sure that good ones are left. */
final class SshRecipe implements Recipe {

    private static final Pattern OLD = Pattern.compile("diffie-hellman-.*-sha1|3des-cbc|arcfour.*|blowfish-cbc|cast128-cbc|aes\\d+-cbc|rijndael-cbc@.*"
            + "|(?:umac-64|hmac-(?:md5|sha1|ripemd160)).*|ssh-rsa|ssh-dss|ssh-rsa-cert.*|ssh-dss-cert.*");
    private static final Pattern LINE = Pattern.compile("(?i)^\\s*(KexAlgorithms|Ciphers|MACs|HostKeyAlgorithms|PubkeyAcceptedAlgorithms|PubkeyAcceptedKeyTypes)([\\s=]+)(\\S+)");
    /** Good choices by setting, each with one that programs have known for years. */
    private static final Map<String, List<String>> GOOD = Map.of(
            "kexalgorithms", List.of("mlkem768x25519-sha256", "curve25519-sha256", "diffie-hellman-group14-sha256"),
            "ciphers", List.of("aes256-gcm@openssh.com", "aes256-ctr"),
            "macs", List.of("hmac-sha2-256-etm@openssh.com", "hmac-sha2-256"),
            "hostkeyalgorithms", List.of("ssh-ed25519", "rsa-sha2-512", "rsa-sha2-256"),
            "pubkeyacceptedalgorithms", List.of("ssh-ed25519", "rsa-sha2-512", "rsa-sha2-256"),
            "pubkeyacceptedkeytypes", List.of("ssh-ed25519", "rsa-sha2-512", "rsa-sha2-256"));

    @Override
    public String id() {
        return "sshd-algorithms";
    }

    @Override
    public String title() {
        return "Remove weak algorithms from an SSH server";
    }

    @Override
    public boolean covers(Finding f) {
        return GOOD.containsKey(f.api().toLowerCase()) && f.rawValue() != null && f.location().path().matches("(?:.*/)?sshd_config(?:\\.d/.*|\\..*)?")
                && (OLD.matcher(f.rawValue()).matches() || f.algorithm().classical() != ClassicalStatus.OK);
    }

    @Override
    public Change change(Finding f, Workspace project) throws NotAutomatic {
        String path = f.location().path();
        String text = project.read(path);
        if (!LINE.matcher(Places.line(text, f.location().line())).find()) {
            throw new NotAutomatic("The setting " + f.api() + " was not found at " + f.location() + ".");
        }
        // The lines are changed together, because a server is only as good as its weakest list.
        String changed = text;
        Set<String> removed = new LinkedHashSet<>();
        Set<String> added = new LinkedHashSet<>();
        List<String> refused = new ArrayList<>();
        int lines = (int) text.lines().count();
        for (int number = 1; number <= lines; number++) {
            String line = Places.line(changed, number);
            if (line.strip().toLowerCase().startsWith("match ")) {
                break;
            }
            Matcher m = LINE.matcher(line);
            if (!m.find()) {
                continue;
            }
            List<String> left = new ArrayList<>();
            List<String> old = new ArrayList<>();
            for (String name : m.group(3).split(",")) {
                (OLD.matcher(name).matches() ? old : left).add(name);
            }
            if (m.group(3).matches("[+^-].*") || old.isEmpty()) {
                if (number == f.location().line()) {
                    throw new NotAutomatic("This line adds to the defaults of the server or takes away from them, so the result depends on its version. "
                            + "Remove the line if you can, because the defaults of current versions are good.");
                }
                continue;
            }
            for (String good : GOOD.get(m.group(1).toLowerCase())) {
                if (!left.contains(good)) {
                    left.add(good.startsWith("mlkem") ? 0 : left.size(), good);
                    added.add(good);
                }
            }
            removed.addAll(old);
            old.forEach(name -> refused.add(m.group(1) + "=" + name));
            changed = Places.withLine(changed, number, line.substring(0, m.start(3)) + String.join(",", left) + line.substring(m.end(3)));
        }
        List<String> caveats = new ArrayList<>(List.of(
                "A program that supports only the removed algorithms can no longer connect. Old file transfer clients are the usual ones.",
                "Keep a session open while you reload the server, so that a mistake cannot lock you out."));
        if (added.contains("mlkem768x25519-sha256")) {
            caveats.add("mlkem768x25519-sha256 needs OpenSSH 9.9 or newer. An older server refuses to start with it, so run \"sshd -t\" there first.");
        }
        String reason = "Programs that do not know the post-quantum key exchange yet need it.";
        List<Kept> kept = List.of(new Kept(path, "ECDH-X25519", reason), new Kept(path, "FFDH-2048", reason),
                new Kept(path, "EdDSA-Ed25519", "OpenSSH has no post-quantum host keys yet."),
                new Kept(path, "RSASSA-PKCS1-SHA-256", "OpenSSH has no post-quantum host keys yet."), new Kept(path, "RSASSA-PKCS1-SHA-512", "OpenSSH has no post-quantum host keys yet."));
        return new Change("Removes " + String.join(", ", removed) + (added.isEmpty() ? "." : ". Adds " + String.join(", ", added) + "."),
                Places.files(path, changed), null, kept,
                List.of(new CryptoCheck(Where.SERVERS, "ssh.sh", null, refused, Map.of("before.conf", settings(text), "after.conf", settings(changed)))), caveats);
    }

    /** Only the lines about algorithms, and only up to the first block that is meant for some users. */
    private static String settings(String text) {
        return text.lines().takeWhile(l -> !l.strip().toLowerCase().startsWith("match ")).filter(l -> LINE.matcher(l).find())
                .collect(Collectors.joining("\n", "", "\n"));
    }
}
