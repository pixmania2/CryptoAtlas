import CryptoJS from 'crypto-js';
import AES from 'crypto-js/aes';
import forge from 'node-forge';
import { ec as EC } from 'elliptic';
import sha1 from 'js-sha1';
import NodeRSA from 'node-rsa';

const curve = new EC('secp256k1'); // AK060

export function seal(text, pass) {
  return AES.encrypt(text, pass).toString(); // AK061
}

export function sealOld(text, key) {
  return CryptoJS.TripleDES.encrypt(text, key, { // AK062
    mode: CryptoJS.mode.ECB,
    padding: CryptoJS.pad.Pkcs7,
  }).toString();
}

export const signature = (payload, secret) => CryptoJS.HmacSHA256(payload, secret).toString(CryptoJS.enc.Hex); // AK063

export function thumbprint(cert) {
  const md = forge.md.sha1.create(); // AK064
  md.update(cert);
  return md.digest().toHex();
}

export const pair = (bits = 1024) => forge.pki.rsa.generateKeyPair({ bits, workers: -1 }); // AK065

export const cacheKey = (parts) => sha1(parts.join('|')); // AK066

export const rsa = new NodeRSA({ b: 512 }); // AK067

export function verify(message, sig, pub) {
  return curve.keyFromPublic(pub).verify(message, sig);
}
