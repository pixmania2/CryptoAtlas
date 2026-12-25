/** Settings of the checkout. Algorithms are chosen here and used elsewhere. */
export const settings = {
  session: { algorithm: 'HS256', minutes: 15 },
  receipts: { cipher: 'aes-256-gcm', legacyCipher: 'des-ede3-cbc' },
};

export const WEBHOOK_HASH = process.env.WEBHOOK_HASH ?? 'sha1';
