package io.cryptoatlas.fix;

import io.cryptoatlas.core.algorithm.ClassicalStatus;
import io.cryptoatlas.core.algorithm.QuantumStatus;
import io.cryptoatlas.core.model.Finding;
import io.cryptoatlas.fix.Change.CryptoCheck;
import io.cryptoatlas.fix.Change.Kept;
import io.cryptoatlas.fix.Change.Where;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** What an nginx server offers to its clients. */
final class NginxRecipe implements Recipe {

    private static final Pattern DIRECTIVE = Pattern.compile("(?m)(?:^|(?<=[{;]))[ \\t]*(ssl_(?:protocols|ciphers|ecdh_curve|prefer_server_ciphers))\\s+([^;#]+);");

    enum Kind {
        PROTOCOLS("nginx-protocols", "ssl_protocols", "Offer TLS 1.3 and drop old versions in nginx"),
        CIPHERS("nginx-ciphers", "ssl_ciphers", "Remove weak ciphers from nginx"),
        CURVE("nginx-hybrid", "ssl_ecdh_curve", "Add a key exchange to nginx that a quantum computer cannot break");

        private final String id;
        private final String directive;
        private final String title;

        Kind(String id, String directive, String title) {
            this.id = id;
            this.directive = directive;
            this.title = title;
        }
    }

    private final Kind kind;

    NginxRecipe(Kind kind) {
        this.kind = kind;
    }

    @Override
    public String id() {
        return kind.id;
    }

    @Override
    public String title() {
        return kind.title;
    }

    @Override
    public boolean covers(Finding f) {
        if (!f.api().equals(kind.directive)) {
            return false;
        }
        boolean quantum = f.algorithm().quantum() == QuantumStatus.VULNERABLE;
        return switch (kind) {
            case PROTOCOLS, CURVE -> quantum;
            case CIPHERS -> old(f);
        };
    }

    private static boolean old(Finding f) {
        return Set.of(ClassicalStatus.BROKEN, ClassicalStatus.DEPRECATED).contains(f.algorithm().classical());
    }

    @Override
    public Change change(Finding f, Workspace project) throws NotAutomatic {
        String path = f.location().path();
        String text = project.read(path);
        int start = offset(text, f.location().line());
        Matcher m = DIRECTIVE.matcher(text);
        while (true) {
            if (!m.find(start)) {
                throw new NotAutomatic("The setting " + kind.directive + " was not found at " + f.location() + ".");
            }
            if (m.group(1).equals(kind.directive)) {
                break;
            }
            start = m.end();
        }
        String value = m.group(2).strip();
        List<String> removed = new ArrayList<>();
        String replacement = switch (kind) {
            case PROTOCOLS -> TlsVersions.replaced(value, " ");
            case CIPHERS -> ciphers(f, project, value, removed);
            case CURVE -> curve(value);
        };
        String changed = text.substring(0, m.start(2)) + m.group(2).replace(value, replacement) + text.substring(m.end(2));
        Map<String, String> confs = Map.of("before.conf", settings(text, m.start()), "after.conf", settings(changed, m.start()));
        List<CryptoCheck> checks = List.of(new CryptoCheck(Where.SERVERS, "nginx.sh", null, kind == Kind.CIPHERS ? List.of(kind.id, String.join(":", removed)) : List.of(kind.id), confs));
        Map<String, String> files = Places.files(path, changed);
        return switch (kind) {
            case PROTOCOLS -> new Change("Offers TLS 1.2 and 1.3 instead of " + String.join(" and ", TlsVersions.on(value)) + ".", files,
                    f.rawValue().equals("TLSv1.2") ? "TLS-1.3" : null, List.of(new Kept(path, "TLS-1.2", "Clients that do not know TLS 1.3 yet need it.")), checks,
                    List.of("Clients that know only TLS 1.0 or 1.1 can no longer connect. Look in the access log for them first, with $ssl_protocol in the log format."));
            case CIPHERS -> new Change("Removes " + String.join(" and ", removed) + " from the list.", files, null, List.of(), checks,
                    List.of("A client that supports nothing better can no longer connect. Look in the access log for them first, with $ssl_cipher in the log format."));
            case CURVE -> new Change("Puts " + TlsRecipe.HYBRID + " first, which combines the key exchange of today with one that a quantum computer cannot break.", files, "ML-KEM-768",
                    project.findings().stream().filter(o -> o.location().path().equals(path) && o.api().equals(kind.directive))
                            .map(o -> new Kept(path, o.algorithm().displayName(), "Browsers and programs that do not know the new key exchange yet need it.")).distinct().toList(),
                    checks, List.of("The server needs OpenSSL 3.5 or newer. With an older one nginx refuses to start, so run \"nginx -t\" there before a reload.",
                    "The first message of a connection grows by about 1,200 bytes. Some old firewalls and load balancers do not expect that."));
        };
    }

    private static String ciphers(Finding f, Workspace project, String value, List<String> removed) throws NotAutomatic {
        String quote = value.startsWith("\"") || value.startsWith("'") ? value.substring(0, 1) : "";
        List<String> left = new ArrayList<>();
        for (String name : value.replace(quote.isEmpty() ? "\0" : quote, "").split("[:\\s]+")) {
            boolean weak = project.findings().stream().anyMatch(o -> name.equals(o.rawValue()) && o.api().equals("ssl_ciphers")
                    && o.location().equals(f.location()) && old(o));
            (weak ? removed : left).add(name);
        }
        if (removed.isEmpty()) {
            throw new NotAutomatic("The cipher " + f.rawValue() + " is not written as an entry of its own.");
        }
        if (left.stream().allMatch(n -> n.startsWith("!"))) {
            left.addAll(0, List.of("ECDHE-ECDSA-AES128-GCM-SHA256", "ECDHE-RSA-AES128-GCM-SHA256", "ECDHE-ECDSA-AES256-GCM-SHA384", "ECDHE-RSA-AES256-GCM-SHA384"));
        }
        return quote + String.join(":", left) + quote;
    }

    private static String curve(String value) throws NotAutomatic {
        if (value.toUpperCase().contains("MLKEM")) {
            throw new NotAutomatic("The new key exchange is already offered here. This entry is only there for clients that do not know it, and can go once none of them is left.");
        }
        return value.equals("auto") ? TlsRecipe.HYBRID + ":X25519:prime256v1" : TlsRecipe.HYBRID + ":" + value;
    }

    private static int offset(String text, int line) {
        int start = 0;
        for (int i = 1; i < line; i++) {
            start = text.indexOf('\n', start) + 1;
        }
        return start;
    }

    /** The TLS settings that hold at a place: those outside any server block, and those of the block around it, which win. */
    static String settings(String text, int place) {
        Map<String, String> found = new LinkedHashMap<>();
        int[] own = null;
        List<int[]> servers = new ArrayList<>();
        Matcher block = Pattern.compile("(?m)^[^#\\n]*?\\bserver\\s*\\{").matcher(text);
        while (block.find()) {
            int end = end(text, block.end());
            servers.add(new int[] {block.end(), end});
            if (place >= block.end() && place < end) {
                own = servers.getLast();
            }
        }
        Matcher m = DIRECTIVE.matcher(text);
        for (boolean inside : new boolean[] {false, true}) {
            m.reset();
            while (m.find()) {
                int at = m.start(1);
                boolean outside = servers.stream().noneMatch(s -> at >= s[0] && at < s[1]);
                boolean here = own != null && at >= own[0] && at < own[1];
                if (inside ? here : outside) {
                    found.put(m.group(1), m.group(2).strip());
                }
            }
        }
        StringBuilder all = new StringBuilder();
        found.forEach((name, value) -> all.append(name).append(' ').append(value).append(";\n"));
        return all.toString();
    }

    private static int end(String text, int start) {
        int depth = 1;
        for (int i = start; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '#') {
                int next = text.indexOf('\n', i);
                i = next < 0 ? text.length() : next;
            } else if (c == '{') {
                depth++;
            } else if (c == '}' && --depth == 0) {
                return i;
            }
        }
        return text.length();
    }
}
