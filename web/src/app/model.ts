/** What the server sends. The names match its API. */

export type Verdict = 'WEAK' | 'QUANTUM' | 'WITHDRAWN' | 'UNKNOWN' | 'OK';
export type Level = 'DECLARED' | 'REACHABLE' | 'CONFIGURED' | 'OBSERVED' | 'NEGOTIATED';
export type Status = 'QUEUED' | 'RUNNING' | 'DONE' | 'FAILED' | 'CANCELLED';

export interface Counts {
  findings: number;
  verdicts: Record<Verdict, number>;
  tests: number;
  parts: number;
  conflicts: number;
  seen: number | null;
}

export interface ScanOptions {
  probe: boolean;
  sourceOnly: boolean;
  recordings: string[];
}

export interface Scan {
  id: number;
  applicationId: number;
  status: Status;
  options: ScanOptions;
  progress: string;
  problem: string | null;
  requestedAt: string;
  finishedAt: string | null;
  toolVersion: string | null;
  counts: Counts | null;
  seconds: number | null;
}

export interface Application {
  id: number;
  name: string;
  folder: string;
  latest: Scan | null;
  current: Scan | null;
}

export interface Place {
  path: string;
  line: number;
  symbol: string;
}

export interface Evidence {
  level: Level;
  detail: string;
  location: Place;
}

export interface Conflict {
  title: string;
  detail: string;
  sides: Evidence[];
}

export interface Row {
  id: string;
  algorithm: string;
  primitive: string;
  verdict: Verdict;
  evidence: Level;
  resolution: 'RESOLVED' | 'PARTIAL' | 'UNRESOLVED';
  part: string;
  api: string;
  rawValue: string | null;
  path: string;
  line: number;
  symbol: string;
  reachable: boolean | null;
  seenRunning: boolean | null;
}

export interface Choice {
  value: string;
  count: number;
}

export interface Page {
  total: number;
  rows: Row[];
  choices: Record<string, Choice[]>;
}

export interface Detail {
  finding: {
    id: string;
    api: string;
    algorithm: { family: string; mode: string | null; digest: string | null; keyBits: number | null };
    rawValue: string | null;
    resolution: Row['resolution'];
    context: 'PRODUCTION' | 'TEST';
    location: Place;
    typeConfidence: boolean;
    trail: { description: string; location: Place }[];
    proof: Evidence[];
    reachable: boolean | null;
    seenRunning: boolean | null;
  };
  name: string;
  verdict: Verdict;
  quantum: 'SAFE' | 'VULNERABLE' | 'DEPENDS' | 'UNKNOWN';
  primitive: string;
  part: string;
  conflicts: Conflict[];
  others: { id: string; name: string; verdict: Verdict }[];
  source: { firstLine: number; lines: string[]; changed: boolean } | null;
}

export type NodeKind = 'PROJECT' | 'MODULE' | 'SERVICE' | 'ENDPOINT' | 'KEY' | 'LIBRARY' | 'ALGORITHM';
export type LinkKind = 'DEPENDS_ON' | 'INCLUDES' | 'SERVES' | 'HOLDS' | 'PRESENTS' | 'USES';

export interface MapNode {
  key: string;
  kind: NodeKind;
  label: string;
  detail: string;
  verdict: Verdict | null;
  /** Written as scan/finding. */
  findings: string[];
}

export interface MapEdge {
  from: string;
  to: string;
  link: LinkKind;
  findings: string[];
}

export interface CryptoMap {
  nodes: MapNode[];
  edges: MapEdge[];
}

export interface Coverage {
  coverage: {
    filesScanned: number;
    failedFiles: string[];
    reducedConfidence: string[];
    notScanned: Record<string, number>;
    classesScanned: number;
    libraries: { library: string; calls: number; reached: number }[];
    notes: string[];
  };
  conflicts: Conflict[];
}

/** Each role may do what the one before it may, and more. */
export type Role = 'VIEWER' | 'EDITOR' | 'ADMIN';

export interface Session {
  /** Whether there are accounts, so that people have to sign in. */
  team: boolean;
  name: string | null;
  role: Role | null;
}

export interface Account {
  id: number;
  name: string;
  role: Role;
  createdAt: string;
}

export interface AccessToken {
  id: number;
  name: string;
  createdAt: string;
  usedAt: string | null;
}

export interface AuditEntry {
  at: string;
  /** Empty for entries from before there was a login, and for what the server did itself. */
  who: string;
  action: string;
  subject: string;
  detail: string;
}
