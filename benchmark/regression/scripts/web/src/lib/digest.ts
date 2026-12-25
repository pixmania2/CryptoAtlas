import * as crypto from "crypto";
import type { BinaryLike } from "crypto";

export interface DigestOptions { algorithm?: string; encoding?: crypto.BinaryToTextEncoding }

const DEFAULTS: Required<DigestOptions> = { algorithm: "sha256", encoding: "hex" };

export function digest(data: BinaryLike, options: DigestOptions = {}): string {
  const { algorithm, encoding } = { ...DEFAULTS, ...options };
  return crypto
    .createHash(algorithm) // AK001
    .update(data)
    .digest(encoding);
}

export const etag = (body: Buffer) => `"${crypto.createHash("md5").update(body).digest("base64")}"`; // AK002

export function gravatar(email: string) {
  const id = md5(email.trim().toLowerCase());
  return `https://www.gravatar.com/avatar/${id}`;
}

function md5(text: string) {
  return hashWith("MD5", text);
}

function hashWith(name: string, text: string) {
  const h = crypto.createHash(name.toLowerCase()); // AK003
  h.update(text, "utf8");
  return h.digest("hex");
}
