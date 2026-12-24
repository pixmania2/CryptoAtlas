import { Detail, Level, Place, Verdict } from './model';

/** Worst first, the order used everywhere. */
export const VERDICTS: Verdict[] = ['WEAK', 'QUANTUM', 'WITHDRAWN', 'UNKNOWN', 'OK'];

export const VERDICT_NAMES: Record<Verdict, string> = {
  WEAK: 'Weak today',
  QUANTUM: 'Quantum-breakable',
  WITHDRAWN: 'Withdrawn',
  UNKNOWN: 'Not known',
  OK: 'No known problem',
};

export const LEVELS: Level[] = ['DECLARED', 'REACHABLE', 'CONFIGURED', 'OBSERVED', 'NEGOTIATED'];

/** Where each kind of evidence comes from. */
export const LEVEL_NAMES: Record<Level, string> = {
  DECLARED: 'Source code',
  REACHABLE: 'Compiled code',
  CONFIGURED: 'Settings and keys',
  OBSERVED: 'Running program',
  NEGOTIATED: 'Server answers',
};

const PRIMITIVES: Record<string, string> = {
  'block-cipher': 'Encryption, block cipher',
  'stream-cipher': 'Encryption, stream cipher',
  ae: 'Encryption with integrity',
  pke: 'Public-key encryption',
  'key-agree': 'Key exchange',
  kem: 'Key encapsulation',
  signature: 'Signature',
  hash: 'Hash',
  mac: 'Message authentication',
  kdf: 'Key derivation',
  drbg: 'Random numbers',
  other: 'Protocol or key',
  unknown: 'Not known',
};

const VALUES: Record<string, string> = {
  SEEN: 'Seen',
  NOT_SEEN: 'Not seen',
  NOT_CHECKED: 'Not checked',
  YES: 'Reachable',
  NO: 'Not reachable',
  PRODUCTION: 'Product',
  TEST: 'Tests',
};

/** A filter value as people read it. */
export function wording(filter: string, value: string): string {
  switch (filter) {
    case 'verdict':
      return VERDICT_NAMES[value as Verdict] ?? value;
    case 'evidence':
      return LEVEL_NAMES[value as Level] ?? value;
    case 'primitive':
      return PRIMITIVES[value] ?? value;
    default:
      return VALUES[value] ?? value;
  }
}

export function place(at: Place): string {
  if (at.path === 'tls://clients') {
    return 'connections from clients';
  }
  return at.line ? `${at.path}:${at.line}` : at.path;
}

/** Evidence is written to be read after a colon, so on its own it needs a capital. Names of calls keep theirs. */
export function sentence(text: string): string {
  return /^[a-z]+ /.test(text) ? text[0].toUpperCase() + text.slice(1) : text;
}

export function count(n: number, one: string, many = one + 's'): string {
  return `${n.toLocaleString('en')} ${n === 1 ? one : many}`;
}

/** What the verdict means for this finding, in one or two sentences. */
export function meaning(d: Detail): string {
  const a = d.finding.algorithm;
  switch (d.verdict) {
    case 'WEAK':
      return weakness(d) + ' Replace it now. This problem does not wait for quantum computers.';
    case 'QUANTUM':
      if (a.family === 'TLS') {
        return `TLS ${a.mode} cannot use the standard post-quantum key exchange, so recorded traffic could be read once quantum computers are large enough.`;
      }
      if (d.primitive === 'signature') {
        return 'A large enough quantum computer could forge these signatures. That matters for as long as something still trusts them.';
      }
      if (d.primitive === 'key-agree' || d.primitive === 'pke') {
        return 'A large enough quantum computer could undo this. Data recorded today could be read then.';
      }
      return 'A large enough quantum computer could work out the private key from the public one.';
    case 'WITHDRAWN':
      return 'Current standards no longer accept it for new use, or limit it to old data.';
    case 'UNKNOWN':
      return 'Cryptography is certainly used here, but nothing the scan read says which algorithm. Recording the running program can settle it.';
    case 'OK':
      return d.quantum === 'DEPENDS'
        ? 'No known problem by itself. Whether it resists quantum computers depends on the key exchange that both sides choose.'
        : 'No known problem, with ordinary or quantum computers.';
  }
}

function weakness(d: Detail): string {
  const a = d.finding.algorithm;
  if (a.mode === 'ecb') {
    return 'ECB mode encrypts equal blocks to equal results, which reveals patterns in the data.';
  }
  if (d.primitive === 'signature' && a.digest && /^(MD\d|SHA-1)$/.test(a.digest)) {
    return `Different documents with the same ${a.digest} hash can be made, so a signature can be moved from one to another.`;
  }
  if (a.keyBits && /^(RSA|DSA|FFDH|ElGamal|EC)/.test(a.family)) {
    return `A ${a.keyBits}-bit ${a.family} key is too short.`;
  }
  return `${d.name} can be broken with ordinary computers.`;
}
