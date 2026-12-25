package io.cryptoatlas.collector.script;

import java.util.Map;

/** Library paths that have more than one spelling. */
final class Names {

    /** JavaScript names that exist without an import, and pages that load a library with a script tag. */
    private static final Map<String, String> JS_GLOBALS = Map.of(
            "crypto", "js:webcrypto", "CryptoJS", "js:crypto-js", "forge", "js:node-forge", "nacl", "js:tweetnacl",
            "sjcl", "js:sjcl", "KJUR", "js:jsrsasign.KJUR", "KEYUTIL", "js:jsrsasign.KEYUTIL", "JSEncrypt", "js:jsencrypt",
            "elliptic", "js:elliptic");

    /** Types that the browser's own crypto object has in TypeScript. */
    private static final Map<String, String> JS_TYPES = Map.of("Crypto", "js:webcrypto", "SubtleCrypto", "js:webcrypto.subtle");

    private Names() {
    }

    static Ref.Lib jsType(String name) {
        String path = JS_TYPES.get(name);
        return path == null ? null : new Ref.Lib(path);
    }

    static Ref jsGlobal(String name) {
        String path = JS_GLOBALS.get(name);
        return path == null ? null : new Ref.Lib(path);
    }

    static String jsModule(String specifier) {
        return canonical("js:" + specifier.replaceFirst("^node:", "").replaceFirst("\\.js$", ""));
    }

    static String canonical(String path) {
        String p = path.endsWith(".default") ? path.substring(0, path.length() - 8) : path;
        if (p.startsWith("js:crypto.webcrypto")) {
            return "js:webcrypto" + p.substring(19);
        }
        if (p.startsWith("js:crypto.subtle")) {
            return "js:webcrypto.subtle" + p.substring(16);
        }
        if (p.startsWith("js:webcrypto.") && !p.startsWith("js:webcrypto.subtle")
                && p.substring(13).matches("(create|generate|pbkdf2|scrypt|hkdf|constants|public|private|sign|verify|diffie|getHashes|getCiphers|encapsulate|decapsulate|hash).*")) {
            return "js:crypto." + p.substring(13); // Node programs may use its crypto module without importing it
        }
        if (p.startsWith("js:jose/")) { // jose/jwt/sign.SignJWT, the paths of an older version
            int name = p.indexOf('.');
            return "js:jose" + (name < 0 ? "" : p.substring(name));
        }
        return p.startsWith("py:Cryptodome.") || p.equals("py:Cryptodome") ? "py:Crypto" + p.substring(13) : p;
    }
}
