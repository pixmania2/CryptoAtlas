import { Status, Verdict } from '../model';

export interface Moment {
  key: string;
  at: string;
  name: string;
  detail: string;
  verdicts: Record<Verdict, number>;
}

export interface Replay {
  id: number;
  status: Status;
  progress: string;
  problem: string | null;
}

export interface Exemption {
  subject: string;
  owner: string;
  reason: string;
  until: string;
  expired: boolean;
  uses: number;
}

export interface History {
  scans: Moment[];
  commits: Moment[];
  replay: Replay | null;
  noReplay: string | null;
  incomplete: boolean;
  rules: { block: Verdict[]; allow: string[]; exceptions: Exemption[]; problem: string | null };
}

export interface Use {
  id: string;
  algorithm: string;
  verdict: Verdict;
  api: string;
  path: string;
  line: number;
  symbol: string;
}

export interface Revision {
  hash: string;
  at: string;
  label: string | null;
  subject: string;
}

export interface Added {
  use: Use;
  by: Revision | null;
  blocked: boolean;
  excused: string | null;
}

export interface Change {
  added: Added[];
  removed: Use[];
  moved: { from: Use; to: Use }[];
  same: number;
  note: string | null;
}
