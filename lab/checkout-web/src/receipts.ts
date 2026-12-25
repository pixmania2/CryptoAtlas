import { createCipheriv, createDecipheriv, randomBytes } from 'node:crypto';
import { digest } from './digests.js';
import { settings } from './settings.js';

export interface SealedReceipt {
  iv: string;
  body: string;
  tag: string;
}

/** Receipts wait in the customer's browser, sealed with a key that stays on the server. */
export class ReceiptStore {
  private readonly cipher = settings.receipts.cipher;

  constructor(private readonly key: Buffer) {}

  seal(receipt: string): SealedReceipt {
    const iv = randomBytes(12);
    const cipher = createCipheriv(this.cipher, this.key, iv); // AK203
    const body = Buffer.concat([cipher.update(receipt, 'utf8'), cipher.final()]);
    return { iv: iv.toString('hex'), body: body.toString('hex'), tag: cipher.getAuthTag().toString('hex') };
  }

  /** Receipts from before 2021 are still opened with the old cipher. */
  openOld(body: Buffer, iv: Buffer): string {
    const { legacyCipher } = settings.receipts;
    const old = createDecipheriv(legacyCipher, this.key.subarray(0, 24), iv); // AK204
    return Buffer.concat([old.update(body), old.final()]).toString('utf8');
  }

  /** Name of the file that a receipt is kept in. */
  static fileName(receipt: string): string {
    return digest(receipt) + '.json';
  }

  /** The printing partner still asks for this. */
  static checksum(receipt: string): string {
    return digest(receipt, 'md5');
  }
}
