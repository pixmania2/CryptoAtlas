package io.cryptoatlas.collector.config;

import io.cryptoatlas.collector.code.CryptoRules;
import io.cryptoatlas.core.algorithm.Algorithm;
import io.cryptoatlas.core.algorithm.AlgorithmNames;
import io.cryptoatlas.core.algorithm.Primitive;
import io.cryptoatlas.core.algorithm.WireNames;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** Decides which settings name cryptography, from the key and the value together. */
final class SettingRules {

    /** @param kind what the setting controls: {@code protocol}, {@code suite}, {@code group}, {@code ssh} or {@code algorithm} */
    record Match(String kind, String raw, Algorithm algorithm) {
    }

    /** Lists of what is forbidden name algorithms that are not used. */
    private static final Pattern FORBIDS = Pattern.compile("disabled|excluded?|forbid|denied|deny|block(ed|list)|legacy-?algorithms|weak");
    /** A word that no list of protocol versions has, or a letter outside ASCII. */
    private static final Pattern SENTENCE = Pattern.compile("(?i)(?:^|\\s)(?!(?:tls|ssl|dtls|all|any|or|and|default)\\b)[a-z]{2,}(?=[\\s.,]|$)|[^\\x00-\\x7F]");
    private static final Pattern PLACEHOLDER = Pattern.compile("\\$\\{[^:}]+:([^}]*)}");

    private SettingRules() {
    }

    static List<Match> read(String key, String value) {
        String k = key.toLowerCase(Locale.ROOT).replace('_', '-');
        String text = value.strip().replaceAll("^[\"']|[\"']$", "");
        Matcher placeholder = PLACEHOLDER.matcher(text);
        if (placeholder.matches()) {
            text = placeholder.group(1);
        }
        String last = k.substring(k.lastIndexOf('.') + 1).replaceAll("\\[\\d+]$", "");
        if (text.isEmpty() || text.length() > 4000 || FORBIDS.matcher(k).find()) {
            return List.of();
        }
        if (k.startsWith("metadata.labels") || k.contains(".metadata.labels")) {
            return List.of(); // free text for people
        }
        if (scram(text) != null) {
            return List.of(new Match("algorithm", text, scram(text)));
        }
        if (last.equals("kexalgorithms") || last.equals("ciphers") && text.contains("-ctr") || last.equals("macs")
                || last.equals("hostkeyalgorithms") || last.startsWith("pubkeyaccepted")) {
            return ssh(text);
        }
        if (k.endsWith("inter.broker.protocol") || last.equals("security-protocol") || k.endsWith("security.protocol")) {
            return text.toUpperCase(Locale.ROOT).endsWith("SSL") ? List.of(new Match("protocol", text, AlgorithmNames.protocol("TLS"))) : List.of();
        }
        if (k.endsWith("sasl.mechanism") || k.endsWith("sasl.enabled.mechanisms") || k.contains("sasl-mechanism")) {
            return each(text, "algorithm", SettingRules::scram);
        }
        if (k.contains("protocol") || k.contains("tls-version") || last.contains("min-version") || last.contains("minversion") || last.contains("maxversion")
                || last.matches("(min|max)protocol")) {
            if (SENTENCE.matcher(text).find()) {
                return List.of(); // a message for people, such as "SSL is not supported"
            }
            return each(text, "protocol", v -> known(protocol(k, v)));
        }
        if (k.contains("group") || k.contains("curve")) {
            return each(text, "group", v -> v.matches("CurveP(256|384|521)") ? WireNames.tlsGroup("P-" + v.substring(6)) : v.matches("(?i)(x25519.*|x448|secp\\w+|prime256v1|p-?(256|384|521).*|ffdhe\\d+|.*mlkem\\d*.*)")
                    ? WireNames.tlsGroup(v) : null);
        }
        if (k.matches(".*secure[.-]?random.*")) {
            return each(text, "algorithm", v -> v.matches("(?i)[\\w-]*(PRNG|DRBG)\\w*") ? known(AlgorithmNames.random(v))
                    : k.contains("drbg") ? known(AlgorithmNames.digest(v)) : null);
        }
        if (k.contains("cipher")) {
            if (text.matches("(?i)(aes|aria|camellia)-?(128|192|256)(-(?!sha)\\w+)?")) { // OpenSSL's name for a cipher on its own, not a TLS suite
                return each(text, "algorithm", v -> known(cipher(v)));
            }
            List<Match> suites = suites(text);
            return suites.isEmpty() ? each(text, "algorithm", v -> known(AlgorithmNames.cipher(v))) : suites;
        }
        if (k.contains("sasl") || !k.matches(".*(algorithm|algo\\b|\\balg\\b|digest|hash|checksum|transformation|password.*encoder|signature|signing|jws|jwe|jwa|hmac|\\bmac\\b|key-?type|encrypt).*")) {
            return List.of();
        }
        if (k.matches(".*key[.-]?(algorithm|alg|algo|type)$")) {
            List<Match> keys = each(text, "algorithm", v -> v.contains("-") && v.startsWith("RSA") ? null : known(AlgorithmNames.keyPair(v)));
            if (!keys.isEmpty()) {
                return keys;
            }
        }
        return each(text, "algorithm", SettingRules::anyAlgorithm);
    }

    private static Algorithm cipher(String name) {
        Matcher m = Pattern.compile("(?i)([a-z]+)-?(\\d{3})(?:-(\\w+))?").matcher(name);
        if (!m.matches()) {
            return AlgorithmNames.unknown(name);
        }
        String family = m.group(1).toLowerCase(Locale.ROOT);
        return m.group(3) == null ? AlgorithmNames.cipher(family.toUpperCase(Locale.ROOT)).withMode(null, null).withKeyBits(Integer.valueOf(m.group(2)))
                : Commands.encryption(family + "-" + m.group(2) + "-" + m.group(3).toLowerCase(Locale.ROOT));
    }

    /** Version names as Java, OpenSSL, Envoy ({@code TLSV1_2}) and Go ({@code VersionTLS12}) write them. */
    private static Algorithm protocol(String key, String value) {
        String v = value.replaceFirst("(?i)^Version(?=TLS|SSL)", "").replaceFirst("(?i)(TLS)_?V?1[_.]?([0-3])$", "$1v1.$2");
        if (v.matches("1\\.[0-3]") && key.matches(".*(tls|ssl).*")) {
            v = "TLSv" + v;
        }
        return v.matches("(?i)(TLS|SSL|DTLS)(v?\\d.*)?") ? AlgorithmNames.protocol(v) : AlgorithmNames.unknown(value);
    }

    /** OpenSSL cipher lists and standard suite names. */
    static List<Match> suites(String text) {
        List<Match> found = new ArrayList<>();
        for (String entry : WireNames.list(text)) {
            if (entry.startsWith("!") || entry.startsWith("-") || entry.startsWith("@")) {
                continue;
            }
            for (Algorithm a : WireNames.suite(entry.replaceFirst("^\\+", ""))) {
                if (found.stream().noneMatch(m -> m.algorithm.equals(a))) {
                    found.add(new Match("suite", entry, a));
                }
            }
        }
        return found;
    }

    static List<Match> ssh(String text) {
        if (text.startsWith("-")) {
            return List.of(); // removes algorithms from the default list
        }
        return each(text.replaceFirst("^[+^]", ""), "ssh", v -> known(WireNames.ssh(v)));
    }

    private static List<Match> each(String text, String kind, Function<String, Algorithm> read) {
        List<Match> found = new ArrayList<>();
        // Names such as "AES/GCM/NoPadding" and "SHA256 with RSA" stay whole; lists use commas, colons or spaces.
        for (String v : kind.equals("algorithm") ? List.of(text.split("\\s*,\\s*")) : WireNames.list(text)) {
            Algorithm a = read.apply(v.strip());
            if (a != null && found.stream().noneMatch(m -> m.algorithm.equals(a))) {
                found.add(new Match(kind, v.strip(), a));
            }
        }
        return found;
    }

    private static Algorithm scram(String name) {
        Matcher m = Pattern.compile("(?i)SCRAM-SHA-(1|256|512)").matcher(name);
        return m.matches() ? AlgorithmNames.kdf("PBKDF2WithHmacSHA" + m.group(1)) : null;
    }

    private static Algorithm anyAlgorithm(String name) {
        if (name.length() < 3 || name.length() > 60 || name.contains(" ") || name.matches("(?i)true|false|\\d+")) {
            return null;
        }
        if (name.matches("(?i)bcrypt|scrypt|argon2(id|i|d)?")) {
            return Algorithm.of(name.toLowerCase(Locale.ROOT), Primitive.KDF);
        }
        if (scram(name) != null) {
            return scram(name);
        }
        if (name.matches("(?i)OAEP")) {
            return AlgorithmNames.cipher("RSA/ECB/OAEPPadding");
        }
        if (name.matches("(?i)pbkdf2(?!.*sha).*")) {
            return Algorithm.of("PBKDF2", Primitive.KDF); // which hash it uses is not said
        }
        if (name.contains("/")) {
            return known(AlgorithmNames.cipher(name));
        }
        return Stream.<Function<String, Algorithm>>of(AlgorithmNames::jose, CryptoRules::service, AlgorithmNames::cipher,
                        AlgorithmNames::secretKeyFactory)
                .map(f -> known(f.apply(name))).filter(java.util.Objects::nonNull).findFirst().orElse(null);
    }

    static Algorithm known(Algorithm a) {
        return a.primitive() == Primitive.UNKNOWN ? null : a;
    }
}
