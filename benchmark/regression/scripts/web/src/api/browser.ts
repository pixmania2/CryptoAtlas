const encoder = new TextEncoder();

export async function fingerprint(text: string): Promise<ArrayBuffer> {
  return crypto.subtle.digest("SHA-1", encoder.encode(text)); // AK050
}

const RSA: RsaHashedKeyGenParams = {
  name: "RSASSA-PKCS1-v1_5",
  modulusLength: 2048,
  publicExponent: new Uint8Array([1, 0, 1]),
  hash: { name: "SHA-256" },
};

export const signer = () => window.crypto.subtle.generateKey(RSA, false, ["sign", "verify"]); // AK051

export async function wrap(password: string, salt: Uint8Array) {
  const { subtle } = globalThis.crypto;
  const base = await subtle.importKey("raw", encoder.encode(password), "PBKDF2", false, ["deriveKey"]); // AK052
  return subtle.deriveKey({ name: "PBKDF2", hash: "SHA-512", salt, iterations: 600000 }, // AK053
    base, { name: "AES-GCM", length: 256 }, true, ["encrypt"]);
}

export async function agree(mine: CryptoKey, theirs: CryptoKey) {
  const pair = await crypto.subtle.generateKey({ name: "ECDH", namedCurve: "P-384" }, true, ["deriveBits"]); // AK054
  return crypto.subtle.deriveBits({ name: "ECDH", public: theirs }, mine ?? pair.privateKey, 256); // AK055
}
