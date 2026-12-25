import { Verdict } from '../model';

export type FixResult = 'PASSED' | 'FAILED' | 'INCOMPLETE' | 'PLAN';
export type Outcome = 'PASSED' | 'FAILED' | 'NOT_SHOWN' | 'NOT_RUN';

export interface Fix {
  id: number;
  applicationId: number;
  application: string;
  findingId: string;
  algorithm: string;
  place: string;
  recipe: string;
  title: string;
  status: 'QUEUED' | 'RUNNING' | 'DONE' | 'FAILED' | 'CANCELLED';
  progress: string;
  problem: string | null;
  result: FixResult | null;
  branch: string | null;
  requestedAt: string;
  finishedAt: string | null;
}

export interface WrittenPlan {
  title: string;
  why: string;
  steps: string[];
}

export interface Check {
  name: string;
  outcome: Outcome;
  detail: string;
}

export interface FixReport {
  summary: string;
  result: FixResult;
  stages: { name: string; outcome: Outcome; summary: string; checks: Check[] }[];
  diff: string;
  solved: string[];
  caveats: string[];
  plan: WrittenPlan | null;
  commit: string | null;
  images: string[];
  toolVersion: string;
  seconds: number;
}

export interface FixDetail {
  fix: Fix;
  report: FixReport | null;
}

/** What can be done about one finding. A plan is there at once; a recipe has to be tried first. */
export interface Advice {
  recipe: string | null;
  title: string;
  plan: WrittenPlan | null;
  latest: Fix | null;
  /** Whether a language model may be asked for a change. */
  draft: boolean;
}

export interface Fixable {
  scanId: number | null;
  groups: { recipe: string; title: string; places: { findingId: string; algorithm: string; verdict: Verdict; place: string; latest: Fix | null }[] }[];
  plans: number;
}

export function isBusy(fix: Fix | null | undefined): boolean {
  return fix?.status === 'QUEUED' || fix?.status === 'RUNNING';
}

/** Where a fix stands, in a few words. */
export function standing(fix: Fix): string {
  switch (fix.status) {
    case 'QUEUED':
      return fix.progress || 'Waiting for its turn';
    case 'RUNNING':
      return fix.progress;
    case 'CANCELLED':
      return 'Cancelled';
    case 'FAILED':
      return 'Could not be tested';
    case 'DONE':
      return { PASSED: 'All six steps passed', FAILED: 'A step failed', INCOMPLETE: 'Not proven', PLAN: 'Needs a person' }[fix.result!];
  }
}

export function mark(fix: Fix): Outcome {
  return fix.status !== 'DONE' ? 'NOT_RUN' : ({ PASSED: 'PASSED', FAILED: 'FAILED', INCOMPLETE: 'NOT_SHOWN', PLAN: 'NOT_SHOWN' } as const)[fix.result!];
}

/** How many of the six steps are behind a fix that is being tested. Its progress reads "Step 3 of 6: ...". */
export function step(fix: Fix): number {
  return Math.max(0, Number(/^Step (\d)/.exec(fix.progress)?.[1] ?? 1) - 1);
}
