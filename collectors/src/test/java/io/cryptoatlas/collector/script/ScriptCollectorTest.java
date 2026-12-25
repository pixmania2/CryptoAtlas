package io.cryptoatlas.collector.script;

import io.cryptoatlas.core.model.CodeContext;
import io.cryptoatlas.core.model.Finding;
import io.cryptoatlas.core.model.Resolution;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ScriptCollectorTest {

    @TempDir
    Path project;

    @Test
    void thisSystemHasTheParsers() {
        assertNull(Parsers.load());
    }

    @Test
    void followsAnAlgorithmFromOneTypeScriptFileToAnother() throws Exception {
        source("src/settings.ts", "export const settings = { cipher: 'aes-128-ecb' };");
        source("src/hash.ts", """
                import { createHash } from 'node:crypto';
                export const hash = (text: string, name = 'sha256') => createHash(name).update(text).digest('hex');
                """);
        source("src/index.ts", """
                import { createCipheriv } from 'crypto';
                import { hash } from './hash.js';
                import { settings } from './settings';
                hash('a');
                hash('b', 'md5');
                export class Box {
                  private cipher = settings.cipher;
                  seal(key: Buffer) { return createCipheriv(this.cipher, key, null); }
                }
                """);
        assertEquals(Set.of("SHA-256", "MD5", "AES-128-ECB"), names());
    }

    @Test
    void readsOptionsThatAreSpreadIntoOthers() throws Exception {
        source("a.js", """
                const jwt = require('jsonwebtoken');
                const common = { expiresIn: '1h' };
                module.exports = (user, key) => jwt.sign({ user }, key, { ...common, algorithm: 'RS256' });
                """);
        assertEquals(Set.of("RSASSA-PKCS1-SHA-256"), names());
    }

    @Test
    void knowsTheBrowsersCryptoByItsType() throws Exception {
        source("a.ts", """
                export class Vault {
                    private subtle: SubtleCrypto;
                    constructor(host: { crypto: Crypto }) { this.subtle = host.crypto.subtle; }
                    hash(data: ArrayBuffer) { return this.subtle.digest('SHA-384', data); }
                }
                export const sign = (crypto: Crypto, key: CryptoKey, data: ArrayBuffer) =>
                    crypto.subtle.sign({ name: 'Ed25519' }, key, data);
                """);
        assertEquals(Set.of("SHA-384", "EdDSA-Ed25519"), names());
    }

    @Test
    void followsAKeyThatIsMadeWhenItCouldNotBeLoaded() throws Exception {
        source("a.py", """
                import OpenSSL
                def key(path, bits):
                    key = None
                    try:
                        key = OpenSSL.crypto.load_privatekey(OpenSSL.crypto.FILETYPE_PEM, open(path).read())
                    except OpenSSL.crypto.Error:
                        pass
                    if not key:
                        key = OpenSSL.crypto.PKey()
                        key.generate_key(OpenSSL.crypto.TYPE_RSA, 1024)
                    cert = OpenSSL.crypto.X509()
                    cert.sign(key, "sha256")
                    cert = OpenSSL.crypto.load_certificate(OpenSSL.crypto.FILETYPE_PEM, path)
                    return cert
                """);
        assertEquals(Set.of("RSA-1024", "RSA/ECDSA-SHA-256"), names());
    }

    @Test
    void namesTheKindOfAlgorithmWhenOnlyTheHashIsUnknown() throws Exception {
        source("a.py", """
                from cryptography.hazmat.primitives.asymmetric import ec
                def sign(key, data, chosen): return key.sign(data, ec.ECDSA(chosen))
                """);
        assertEquals(Set.of("ECDSA"), names());
    }

    @Test
    void ignoresNamesThatOnlyLookLikeCryptography() throws Exception {
        source("a.js", """
                const crypto = require('./crypto');
                crypto.createHash('md5');
                const text = "createHash('sha1')"; // crypto.createHash('md4')
                """);
        source("crypto.js", "exports.createHash = name => name;");
        source("b.py", """
                class hashlib:
                    @staticmethod
                    def md5(x): return x
                hashlib.md5(b'')
                """);
        assertEquals(List.of(), scan().findings());
    }

    @Test
    void followsPythonDefaultsNamedArgumentsAndClassAttributes() throws Exception {
        source("pay/__init__.py", "");
        source("pay/settings.py", """
                class Settings:
                    algorithm = "ES256"
                settings = Settings()
                """);
        source("pay/keys.py", """
                import hashlib, hmac, jwt
                from .settings import settings
                def tag(key, text, *, digest=hashlib.sha256):
                    return hmac.new(key, text, digest)
                def token(key):
                    return jwt.encode({}, key, algorithm=settings.algorithm)
                """);
        source("pay/use.py", """
                import hashlib
                from pay import keys
                keys.tag(b'', b'')
                keys.tag(b'', b'', digest=hashlib.sha1)
                """);
        assertEquals(Set.of("HMAC-SHA-256", "HMAC-SHA-1", "ECDSA-P-256-SHA-256"), names());
    }

    @Test
    void aCertificateThatIsSignedCountsAsASignature() throws Exception {
        source("ca.py", """
                from cryptography import x509
                from cryptography.hazmat.primitives import hashes
                def issue(key):
                    builder = x509.CertificateBuilder().not_valid_before(None)
                    builder = builder.serial_number(1)
                    return builder.sign(key, hashes.SHA256())
                """);
        assertEquals(Set.of("RSA/ECDSA-SHA-256"), names());
    }

    @Test
    void saysWhenTheEnvironmentDecides() throws Exception {
        source("a.py", """
                import hashlib, os
                hashlib.new(os.environ["HASH"])
                hashlib.new(os.environ.get("HASH", "sha512"))
                """);
        List<Finding> found = scan().findings();
        assertEquals(List.of(Resolution.UNRESOLVED, Resolution.PARTIAL), found.stream().map(Finding::resolution).toList());
        assertEquals("SHA-512", found.getLast().algorithm().displayName());
    }

    @Test
    void keepsTestsApart() throws Exception {
        source("tests/test_a.py", "import hashlib\nhashlib.md5(b'')\n");
        source("src/a.test.ts", "import { createHash } from 'crypto';\ncreateHash('md5');\n");
        assertEquals(List.of(CodeContext.TEST, CodeContext.TEST), scan().findings().stream().map(Finding::context).toList());
    }

    @Test
    void skipsLibrariesAndPackedFilesAndSurvivesBrokenOnes() throws Exception {
        source("node_modules/x/index.js", "require('crypto').createHash('md5');");
        source("public/app.js", "require('crypto').createHash('md5');" + "var a=1;".repeat(20_000));
        source("broken.js", "const c = require('crypto');\nlet x = = 3;\nc.createHash('sha1');\n");
        ScriptCollector.Result result = scan();
        assertEquals(Set.of("SHA-1"), result.findings().stream().map(f -> f.algorithm().displayName()).collect(Collectors.toSet()));
        assertEquals(List.of("broken.js"), result.broken());
        assertEquals(List.of(), result.failed());
        assertTrue(result.notes().getFirst().contains("app.js"), result.notes().toString());
    }

    private void source(String path, String text) throws Exception {
        Path file = project.resolve(path);
        Files.createDirectories(file.getParent());
        Files.writeString(file, text);
    }

    private ScriptCollector.Result scan() throws Exception {
        return new ScriptCollector(s -> { }).scan(project);
    }

    private Set<String> names() throws Exception {
        return scan().findings().stream().map(f -> f.algorithm().displayName()).collect(Collectors.toSet());
    }
}
