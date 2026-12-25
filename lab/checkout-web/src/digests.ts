import { createHash, createHmac, type BinaryLike } from 'node:crypto';

/** Every digest of the checkout goes through here, so the algorithm is only known to the callers. */
export function digest(text: BinaryLike, algorithm = 'sha256'): string {
  return createHash(algorithm).update(text).digest('hex'); // AK200
}

export function sign(text: BinaryLike, key: string, algorithm: string): string {
  return createHmac(algorithm, key).update(text).digest('base64'); // AK201
}
