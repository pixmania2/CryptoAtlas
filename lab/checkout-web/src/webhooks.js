import { generateKeyPairSync, createSign } from 'node:crypto';
import https from 'node:https';
import { sign } from './digests.js';
import { WEBHOOK_HASH } from './settings.js';

/** Tells a shop that a payment went through. */
export function notifyShop(shop, payment) {
  const body = JSON.stringify(payment);
  const agent = new https.Agent({ minVersion: shop.old ? 'TLSv1' : 'TLSv1.2' }); // AK208
  const request = https.request(shop.url, { method: 'POST', agent });
  request.setHeader('X-Fernway-Signature', sign(body, shop.secret, WEBHOOK_HASH));
  request.end(body);
}

/** A new shop gets its own key pair. */
export function enrol() {
  const shopKeys = generateKeyPairSync('ec', { namedCurve: 'prime256v1' }); // AK209
  const signer = createSign('SHA256'); // AK210
  signer.update('enrolled');
  return { proof: signer.sign(shopKeys.privateKey, 'hex'), publicKey: shopKeys.publicKey };
}
