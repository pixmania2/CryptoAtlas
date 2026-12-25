/** Runs in the customer's browser, before card details leave it. */
const CARD_KEY: RsaHashedImportParams = { name: 'RSA-OAEP', hash: 'SHA-256' };

export async function sealCard(card: string, publicKey: ArrayBuffer): Promise<ArrayBuffer> {
  const key = await crypto.subtle.importKey('spki', publicKey, CARD_KEY, false, ['encrypt']); // AK211
  return crypto.subtle.encrypt({ name: 'RSA-OAEP' }, key, new TextEncoder().encode(card)); // AK212
}
