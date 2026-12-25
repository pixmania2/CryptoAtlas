'use strict';
const { createCipheriv, createDecipheriv, randomBytes, scryptSync, timingSafeEqual } = require('crypto');

const LEGACY = 'aes-256-cbc';
const CURRENT = { cipher: 'aes-256-gcm', iv: 12 };

function key(password, salt) {
  return scryptSync(password, salt, 32); // AK010
}

function encrypt(plain, password) {
  const salt = randomBytes(16);
  const iv = randomBytes(CURRENT.iv);
  const cipher = createCipheriv(CURRENT.cipher, key(password, salt), iv); // AK011
  return Buffer.concat([salt, iv, cipher.update(plain), cipher.final(), cipher.getAuthTag()]);
}

function decrypt(blob, password, version) {
  const algorithm = version === 1 ? LEGACY : CURRENT.cipher;
  const d = createDecipheriv(algorithm, key(password, blob.subarray(0, 16)), blob.subarray(16, 28)); // AK012
  return d.update(blob.subarray(28));
}

module.exports = { encrypt, decrypt, equal: (a, b) => timingSafeEqual(a, b) };
