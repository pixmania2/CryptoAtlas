package io.cryptoatlas.collector.config;

import io.cryptoatlas.collector.config.SettingRules.Match;
import io.cryptoatlas.core.algorithm.Algorithm;
import io.cryptoatlas.core.algorithm.AlgorithmNames;
import io.cryptoatlas.core.algorithm.Primitive;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reads the {@code openssl}, {@code keytool} and {@code ssh-keygen} commands in Dockerfiles and scripts. */
final class Commands {

    record Use(String api, Match match, int line) {
    }

    private static final Pattern COMMAND = Pattern.compile("\\b(openssl|keytool|ssh-keygen|(?:md5|sha1|sha224|sha256|sha384|sha512)sum)\\s+([^\\n;&|]*)");
    private static final Pattern JVM_OPTION = Pattern.compile("-D((?:jdk\\.tls|https|javax\\.net\\.ssl)[\\w.]*)=[\"']?([^\\s\"']+)");

    private Commands() {
    }

    static List<Use> read(String text) {
        List<Use> uses = new ArrayList<>();
        String[] lines = text.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            int start = i;
            StringBuilder whole = new StringBuilder(lines[i].stripTrailing());
            while (whole.toString().endsWith("\\") && i + 1 < lines.length) {
                whole.setLength(whole.length() - 1);
                // Remember where each physical line began, so that the finding points at the right one.
                whole.append(" \u0001").append(lines[++i].stripTrailing());
            }
            String line = whole.toString().replaceAll("\"\\s*,\\s*\"", " "); // RUN ["openssl", "genrsa"]
            if (line.stripLeading().startsWith("#")) {
                continue;
            }
            Matcher option = JVM_OPTION.matcher(line);
            while (option.find()) {
                int at = lineOf(line, option.start(), start);
                SettingRules.read(option.group(1), option.group(2)).forEach(m -> uses.add(new Use(option.group(1), m, at)));
            }
            Matcher command = COMMAND.matcher(line);
            while (command.find()) {
                int at = lineOf(line, command.start(), start);
                List<String> args = List.of(command.group(2).replace("\u0001", " ").replaceAll("[\"'\\[\\]]", "").strip().split("\\s+"));
                for (Algorithm a : switch (command.group(1)) {
                    case "openssl" -> openssl(args);
                    case "keytool" -> keytool(args);
                    case "ssh-keygen" -> sshKeygen(args);
                    default -> List.of(AlgorithmNames.digest(command.group(1).replace("sum", "")));
                }) {
                    uses.add(new Use(command.group(1) + (command.group(1).endsWith("sum") ? "" : " " + args.getFirst()), new Match("command", a.displayName(), a), at));
                }
            }
        }
        return uses;
    }

    private static int lineOf(String joined, int position, int start) {
        return start + 1 + (int) joined.substring(0, position).chars().filter(c -> c == '\u0001').count();
    }

    private static String after(List<String> args, String flag) {
        int i = args.indexOf(flag);
        return i >= 0 && i + 1 < args.size() ? args.get(i + 1) : null;
    }

    private static List<Algorithm> openssl(List<String> args) {
        List<Algorithm> found = new ArrayList<>();
        String last = args.getLast();
        switch (args.getFirst()) {
            case "genrsa" -> {
                found.add(AlgorithmNames.keyPair("RSA").withKeyBits(last.matches("\\d+") ? Integer.valueOf(last) : 2048));
                protection(found, args);
            }
            case "ecparam" -> curve(found, after(args, "-name"));
            case "dhparam" -> found.add(AlgorithmNames.keyAgreement("DH").withKeyBits(last.matches("\\d+") ? Integer.valueOf(last) : 2048));
            case "genpkey" -> {
                String type = after(args, "-algorithm");
                String options = String.join(" ", args);
                Matcher bits = Pattern.compile("rsa_keygen_bits:(\\d+)").matcher(options);
                Matcher curve = Pattern.compile("ec_paramgen_curve:([\\w-]+)").matcher(options);
                if (curve.find()) {
                    curve(found, curve.group(1));
                } else if (type != null) {
                    Algorithm a = AlgorithmNames.keyPair(type);
                    found.add(a.family().equals("RSA") ? a.withKeyBits(bits.find() ? Integer.valueOf(bits.group(1)) : 2048) : a);
                }
                protection(found, args);
            }
            case "req" -> {
                String key = after(args, "-newkey");
                if (key != null && key.startsWith("rsa")) {
                    found.add(AlgorithmNames.keyPair("RSA").withKeyBits(key.contains(":") ? Integer.valueOf(key.substring(4)) : 2048));
                } else if (key != null && !key.startsWith("ec")) {
                    found.add(AlgorithmNames.keyPair(key));
                } else if (key != null) {
                    Matcher curve = Pattern.compile("(?:ec_paramgen_curve:|ecparam -name )([\\w-]+)").matcher(String.join(" ", args));
                    curve(found, curve.find() ? curve.group(1) : null);
                }
                digest(found, args);
            }
            case "dgst", "x509", "ca" -> digest(found, args);
            case "enc" -> {
                args.stream().filter(a -> a.matches("-(aes|des|rc4|bf|camellia|chacha|aria).*")).forEach(a -> found.add(encryption(a.substring(1))));
                if (args.contains("-pbkdf2") || args.contains("-iter")) {
                    found.add(Algorithm.of("PBKDF2", Primitive.KDF));
                }
            }
            default -> {
            }
        }
        return found.stream().filter(a -> SettingRules.known(a) != null).toList();
    }

    private static void curve(List<Algorithm> found, String name) {
        Algorithm a = AlgorithmNames.keyPair("EC");
        String curve = name == null ? null : AlgorithmNames.curve(name);
        found.add(curve == null ? a : a.withCurve(curve).withKeyBits(AlgorithmNames.curveBits(curve)));
    }

    /** The cipher that locks a new private key, such as {@code -aes256}. */
    private static void protection(List<Algorithm> found, List<String> args) {
        for (String a : args) {
            Matcher aes = Pattern.compile("-aes-?(128|192|256)(?:-cbc)?").matcher(a);
            if (aes.matches()) {
                found.add(encryption("aes-" + aes.group(1) + "-cbc"));
            } else if (a.equals("-des3")) {
                found.add(encryption("des3"));
            }
        }
    }

    private static void digest(List<Algorithm> found, List<String> args) {
        args.stream().filter(a -> a.matches("-(md5|sha1|sha\\d{3}|sha3-\\d{3})")).forEach(a -> found.add(AlgorithmNames.digest(a.substring(1))));
    }

    static Algorithm encryption(String name) {
        Matcher aes = Pattern.compile("(aes|aria|camellia)-(\\d{3})-(\\w+)").matcher(name);
        if (aes.matches()) {
            return AlgorithmNames.cipher(aes.group(1).toUpperCase(Locale.ROOT) + "/" + aes.group(3).toUpperCase(Locale.ROOT) + "/NoPadding")
                    .withKeyBits(Integer.valueOf(aes.group(2)));
        }
        return AlgorithmNames.cipher(name.startsWith("des3") || name.startsWith("des-ede3") ? "DESede/CBC/PKCS5Padding"
                : name.startsWith("des") ? "DES/CBC/PKCS5Padding" : name.startsWith("bf") ? "Blowfish/CBC/PKCS5Padding"
                : name.startsWith("chacha") ? "ChaCha20" : name);
    }

    private static List<Algorithm> keytool(List<String> args) {
        List<Algorithm> found = new ArrayList<>();
        if (args.contains("-genkeypair") || args.contains("-genkey")) {
            String type = after(args, "-keyalg");
            String size = after(args, "-keysize");
            String group = after(args, "-groupname");
            Algorithm a = AlgorithmNames.keyPair(type == null ? "DSA" : type);
            if (a.family().equals("EC")) {
                curve(found, group != null ? group : size != null ? "P-" + size : null);
            } else {
                found.add(size == null ? a : a.withKeyBits(Integer.valueOf(size)));
            }
        }
        String signature = after(args, "-sigalg");
        if (signature != null) {
            found.add(AlgorithmNames.signature(signature));
        }
        return found;
    }

    private static List<Algorithm> sshKeygen(List<String> args) {
        String type = after(args, "-t");
        String bits = after(args, "-b");
        if (type == null) {
            return List.of();
        }
        return switch (type) {
            case "rsa" -> List.of(AlgorithmNames.keyPair("RSA").withKeyBits(bits == null ? 3072 : Integer.valueOf(bits)));
            case "dsa" -> List.of(AlgorithmNames.keyPair("DSA").withKeyBits(1024));
            case "ecdsa" -> List.of(AlgorithmNames.keyPair("EC").withCurve("P-" + (bits == null ? "256" : bits)).withKeyBits(bits == null ? 256 : Integer.valueOf(bits)));
            case "ed25519" -> List.of(AlgorithmNames.keyPair("Ed25519"));
            default -> List.of();
        };
    }
}
