package io.cryptoatlas.server;

import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Takes texts that look like passwords and keys out of code before a language model sees it, and puts them back into its
 * answer. It goes by names and by looks, so it can miss one; that is why a person sees the question first.
 */
final class Secrets {

    private static final Pattern PRIVATE_KEY = Pattern.compile("-----BEGIN [A-Z ]*PRIVATE KEY-----.*?(?:-----END [A-Z ]*PRIVATE KEY-----|\\z)", Pattern.DOTALL);
    private static final Pattern NAMED = Pattern.compile(
            "(?i)[\\w.\"'-]*(?:passw(?:or)?d|passphrase|secret|token|api_?key|private_?key|credential|encryption_?key|salt)[\\w\"'\\]-]*[^\\S\\n]*(?:[:=(,]|=>)[^\"'`\\n]{0,40}([\"'`])((?:\\\\.|(?!\\1)[^\\n\\\\]){4,})\\1");
    private static final Pattern QUOTED = Pattern.compile("([\"'`])([A-Za-z0-9+/=_-]{20,})\\1");
    /** Names of algorithms are long too, and hiding them would hide what the question is about. */
    private static final Pattern ALGORITHM = Pattern.compile("AES|RSA|SHA|Hmac|TLS|ECDH|ECDSA|PKCS|Padding|With|[a-z]+(?:-[a-z0-9]+)+");
    private static final double RANDOM = 3.3;

    private final Map<String, String> hidden = new HashMap<>();

    String hide(String code) {
        String text = replace(PRIVATE_KEY, 0, code);
        text = replace(NAMED, 2, text);
        return replace(QUOTED, 2, text);
    }

    int count() {
        return hidden.size();
    }

    String restore(String answer) {
        String text = answer;
        for (Map.Entry<String, String> h : hidden.entrySet()) {
            text = text.replace(h.getValue(), h.getKey());
        }
        return text;
    }

    private String replace(Pattern pattern, int group, String text) {
        Matcher m = pattern.matcher(text);
        StringBuilder all = new StringBuilder();
        int from = 0;
        while (m.find()) {
            String found = m.group(group);
            if (found.startsWith("HIDDEN_") || pattern == QUOTED && (ALGORITHM.matcher(found).find() || entropy(found) < RANDOM)) {
                continue;
            }
            all.append(text, from, m.start(group)).append(hidden.computeIfAbsent(found, f -> "HIDDEN_" + (hidden.size() + 1) + "_"));
            from = m.end(group);
        }
        return all.append(text, from, text.length()).toString();
    }

    /** Bits for each character: about 4 and more for random keys, less for words. */
    private static double entropy(String text) {
        return text.chars().boxed().collect(Collectors.groupingBy(c -> c, Collectors.counting())).values().stream()
                .mapToDouble(n -> (double) n / text.length()).map(p -> -p * Math.log(p) / Math.log(2)).sum();
    }
}
