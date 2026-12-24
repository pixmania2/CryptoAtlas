import { Resource, Signal, linkedSignal } from '@angular/core';

/** What the server sends about risk and plans. The names match its API. */

export type Threat = 'READ_LATER' | 'FORGED_LATER' | 'WEAK_TODAY';
export type Totals = Record<Threat, number>;

export interface Assumptions {
  qDay: number;
  migrationYears: number;
  exposureWeight: number;
  withdrawn: number;
}

export interface Settings {
  assumptions: Assumptions;
  start: Assumptions;
  early: number;
  middle: number;
  late: number;
  source: string;
}

export interface Input {
  name: string;
  value: number;
  origin: 'OWNER' | 'FILE' | 'EVIDENCE' | 'INHERITED' | 'ASSUMPTION' | 'DEFAULT' | 'CALCULATED';
  why: string;
}

export interface Score {
  threat: Threat;
  value: number;
  until: number | null;
  chance: number;
  inputs: Input[];
}

export interface Facts {
  exposure: number | null;
  criticality: number | null;
  secretYears: number | null;
  trustYears: number | null;
}

export type Fact = keyof Facts;

export interface Part {
  key: string;
  application: number;
  name: string;
  facts: Record<Fact, Input>;
  /** What was set in the app, without what comes from elsewhere. */
  set: Facts;
  totals: Totals;
}

export interface RiskRow {
  part: string;
  threat: Threat;
  algorithm: string;
  findings: number;
  points: number;
  highest: number;
  until: number | null;
  chance: number;
  scan: number;
  worst: string;
}

export interface Exposure {
  now: number;
  assumptions: Assumptions;
  chances: { year: number; chance: number }[];
  totals: Totals;
  cases: { qDay: number; totals: Totals }[];
  parts: Part[];
  rows: RiskRow[];
  scored: number;
  unknown: number;
}

export interface Scenario {
  assumptions: Assumptions;
  daysPerMonth: number;
  monthsPerWave: number;
  waits: Record<string, number>;
  dropped: string[];
  days: Record<string, number>;
}

export interface Step {
  id: string;
  change: string;
  title: string;
  system: string;
  parts: string[];
  findings: string[];
  needs: { step: string; why: string }[];
  days: number;
  estimated: boolean;
  wave: number;
  start: number;
  end: number;
  before: number;
  after: number;
  reason: string;
  advice: string;
}

export interface Point {
  years: number;
  planned: number;
  nothing: number;
}

export interface Plan {
  steps: Step[];
  curve: Point[];
  days: number;
  years: number;
  unknown: number;
}

export interface SavedPlan {
  id: number;
  application: number | null;
  name: string;
  createdAt: string;
  scenario: Scenario;
  plan: Plan;
}

export const THREATS: Threat[] = ['READ_LATER', 'FORGED_LATER', 'WEAK_TODAY'];

export const THREAT_NAMES: Record<Threat, string> = {
  READ_LATER: 'Recorded now, read later',
  FORGED_LATER: 'Forged later',
  WEAK_TODAY: 'Weak today',
};

/** The part's own name, without the application in front. */
export function partName(key: string): string {
  return key.slice(key.indexOf('/') + 1);
}

export function points(n: number): string {
  return n.toLocaleString('en', { maximumFractionDigits: n < 10 ? 1 : 0 });
}

export function sum(t: Totals): number {
  return t.READ_LATER + t.FORGED_LATER + t.WEAK_TODAY;
}

/** The last answer, which stays on the screen while the next one is on its way. */
export function steady<T>(resource: Resource<T | undefined>): Signal<T | undefined> {
  return linkedSignal<T | undefined, T | undefined>({
    source: () => (resource.hasValue() ? resource.value() : undefined),
    computation: (next, before) => next ?? before?.value,
  });
}
