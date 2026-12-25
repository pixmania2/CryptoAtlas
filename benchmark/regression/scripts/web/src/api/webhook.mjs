import crypto, { createHmac, createSign } from 'node:crypto';
import { digest } from '../lib/digest.js';

const PROVIDERS = {
  github: { header: 'x-hub-signature-256', algo: 'sha256' },
  dropbox: { header: 'x-dropbox-signature', algo: 'sha256' },
  legacy: { header: 'x-hub-signature', algo: 'sha1' },
};

export function verify(provider, secret, body) {
  const { algo } = PROVIDERS[provider];
  return createHmac(algo, secret).update(body).digest('hex'); // AK070
}

export function sign(body, key) {
  const s = createSign('RSA-SHA512'); // AK071
  s.write(body);
  s.end();
  return s.sign(key, 'hex');
}

export function checksum(body) {
  return digest(body, { algorithm: 'sha3-256' });
}

export function unwrap(privateKey, buffer) {
  return crypto.privateDecrypt({ key: privateKey, padding: crypto.constants.RSA_PKCS1_OAEP_PADDING, oaepHash: 'sha256' }, buffer); // AK072
}

for (const name of ['prime256v1', 'secp521r1']) {
  crypto.createECDH(name).generateKeys(); // AK073
}
const dh = crypto.getDiffieHellman('modp14'); // AK074
export { dh };
