import { Row, Verdict } from '../model';
import { Exposure, Plan, partName } from '../risk/model';
import { VERDICTS } from '../words';

/**
 * Where every use of cryptography stands in each view of the results. Nothing here draws. A solid is about one unit
 * wide in every view, and the camera moves until all of them fit.
 */

export type View = 'globe' | 'map' | 'kinds' | 'time' | 'plan';
export const VIEWS: View[] = ['globe', 'map', 'kinds', 'time', 'plan'];

export type Vec = [number, number, number];

/** One use of cryptography. */
export interface Solid {
  id: string;
  algorithm: string;
  part: string;
  verdict: Verdict;
  path: string;
  line: number;
  /** The year up to which it matters, or null when no quantum computer is needed or nothing is wrong. */
  until: number | null;
  /** When the plan has replaced it, in years from now, or null when no step does. */
  fixed: number | null;
  /** Its step in the plan. */
  step: number | null;
}

export interface Spot {
  at: Vec;
  /** Which way is up, on the globe. */
  up: Vec;
  /** False in views that have nothing to say about it. */
  shown: boolean;
}

export interface Label {
  text: string;
  detail: string;
  at: Vec;
  /** The one with the higher weight stays when two would overlap. */
  weight: number;
}

export interface Line {
  from: Vec;
  to: Vec;
}

export interface Arrangement {
  spots: Spot[];
  labels: Label[];
  lines: Line[];
  low: Vec;
  high: Vec;
}

export interface Territory {
  part: string;
  count: number;
  /** Its borders on the globe, as longitudes. */
  west: number;
  east: number;
}

const UP: Vec = [0, 1, 0];
const SPACE = 1.16;
/** Room for one solid on the globe. */
const ROOM = 1.72;
/** Stretches the unrolled globe to a shape that suits a screen. Areas stay equal, as in the Gall-Peters projection. */
const STRETCH = Math.SQRT2;
export const YEAR_WIDTH = 0.75;
export const NOW = 2027;

/**
 * Joins the findings with their scores and their steps. A score is known for each algorithm in a part, so
 * certificates that end in different years share the last one.
 */
export function solids(rows: Row[], exposure: Exposure | undefined, plan: Plan | undefined): Solid[] {
  const until = new Map<string, number>();
  for (const r of exposure?.rows ?? []) {
    if (r.until !== null) {
      const key = partName(r.part) + '|' + r.algorithm;
      until.set(key, Math.max(until.get(key) ?? 0, r.until));
    }
  }
  const steps = new Map<string, number>();
  plan?.steps.forEach((s, i) => s.findings.forEach((f) => steps.set(f.slice(f.indexOf('/') + 1), i)));
  return rows.map((r) => {
    const step = steps.get(r.id) ?? null;
    return {
      id: r.id,
      algorithm: r.algorithm,
      part: r.part,
      verdict: r.verdict,
      path: r.path,
      line: r.line,
      until: until.get(r.part + '|' + r.algorithm) ?? null,
      step,
      fixed: step === null ? null : plan!.steps[step].end,
    };
  });
}

export function radius(n: number): number {
  return Math.max(2.4, ROOM * Math.sqrt(n / (4 * Math.PI)));
}

/** A point of the globe, by longitude and by the sine of its latitude. */
export function onGlobe(longitude: number, height: number, r: number): Vec {
  const ring = Math.sqrt(Math.max(0, 1 - height * height)) * r;
  return [ring * Math.sin(longitude), height * r + r, ring * Math.cos(longitude)];
}

/** The same point after the globe is unrolled. North is at the back. */
export function onMap(longitude: number, height: number, r: number): Vec {
  return [(longitude * r) / STRETCH, 0, -height * r * STRETCH];
}

/** Spreads the solids evenly over a globe on which every part has a territory as large as its share. */
function geography(all: Solid[]): { places: { longitude: number; height: number }[]; territories: Territory[] } {
  const n = all.length;
  const golden = Math.PI * (3 - Math.sqrt(5));
  const free = Array.from({ length: n }, (_, i) => {
    const turn = (i * golden) % (2 * Math.PI);
    return { longitude: turn - Math.PI, height: 0.94 * (1 - (2 * i + 1) / n) };
  }).sort((a, b) => a.longitude - b.longitude);
  const places: { longitude: number; height: number }[] = new Array(n);
  const territories: Territory[] = [];
  let start = 0;
  for (const [part, members] of byPart(all)) {
    const own = free.slice(start, start + members.length).sort((a, b) => b.height - a.height);
    members.forEach((m, i) => (places[m] = own[i])); // the worst ones in the north
    const end = start + members.length;
    territories.push({
      part,
      count: members.length,
      west: start === 0 ? -Math.PI : (free[start - 1].longitude + free[start].longitude) / 2,
      east: end === n ? Math.PI : (free[end - 1].longitude + free[end].longitude) / 2,
    });
    start = end;
  }
  return { places, territories };
}

export function territories(all: Solid[]): Territory[] {
  return geography(all).territories;
}

/** The places of the solids of each part, the largest part first and the worst solid of each first. */
function byPart(all: Solid[]): [string, number[]][] {
  const parts = new Map<string, number[]>();
  all.forEach((s, i) => parts.set(s.part, [...(parts.get(s.part) ?? []), i]));
  const rank = (i: number) => VERDICTS.indexOf(all[i].verdict);
  parts.forEach((members) => members.sort((a, b) => rank(a) - rank(b)));
  return [...parts].sort((a, b) => b[1].length - a[1].length || a[0].localeCompare(b[0]));
}

export function arrange(view: View, all: Solid[], plan?: Plan): Arrangement {
  switch (view) {
    case 'globe':
    case 'map':
      return world(all, view === 'globe');
    case 'kinds':
      return kinds(all);
    case 'time':
      return time(all);
    case 'plan':
      return waves(all, plan);
  }
}

function world(all: Solid[], round: boolean): Arrangement {
  const r = radius(all.length);
  const { places, territories } = geography(all);
  const place = round ? onGlobe : onMap;
  const spots = places.map(({ longitude, height }): Spot => {
    const [x, y, z] = place(longitude, height, r);
    const up: Vec = round ? [x / r, y / r - 1, z / r] : UP;
    return { at: [x + up[0] * 0.5, y + up[1] * 0.5, z + up[2] * 0.5], up, shown: true };
  });
  const edge = r + 1;
  return {
    spots,
    labels: round
      ? []
      : territories.map((t) => ({ text: t.part, detail: String(t.count), at: onMap((t.west + t.east) / 2, -1.09, r), weight: t.count })),
    lines: [],
    low: round ? [-edge, r - edge, -edge] : onMap(-Math.PI, 1, r),
    high: round ? [edge, r + edge, edge] : onMap(Math.PI, -1.12, r),
  };
}

/** Five columns on equal feet, so that their heights compare. */
function kinds(all: Solid[]): Arrangement {
  const groups = VERDICTS.map((v) => all.flatMap((s, i) => (s.verdict === v ? [i] : []))).map((g, i) => ({ verdict: VERDICTS[i], members: g })).filter((g) => g.members.length);
  const side = Math.max(2, Math.round(Math.cbrt(Math.max(1, ...groups.map((g) => g.members.length)) / 2)));
  const pitch = side * SPACE + 1.7;
  const a = blank(all);
  groups.forEach((g, column) => {
    const x = (column - (groups.length - 1) / 2) * pitch;
    const top = pile(a, g.members, x, 0, side, side);
    a.labels.push({ text: g.verdict, detail: String(g.members.length), at: [x, top + 0.7, 0], weight: g.members.length });
  });
  return framed(a, 1.2);
}

/** Along the years until which it matters, one row for each part. */
function time(all: Solid[]): Arrangement {
  const a = blank(all);
  const rows = byPart(all)
    .map(([part, members]) => ({ part, members: members.filter((i) => all[i].until !== null) }))
    .filter((r) => r.members.length)
    .sort((x, y) => y.members.length - x.members.length);
  const pitch = SPACE + 0.75;
  rows.forEach(({ part, members }, row) => {
    const z = (row - (rows.length - 1) / 2) * pitch;
    const years = new Map<number, number[]>();
    for (const i of members) {
      const year = Math.round(Math.min(2061, all[i].until!));
      years.set(year, [...(years.get(year) ?? []), i]);
    }
    let last = 0;
    let top = 0;
    for (const [year, own] of [...years].sort(([x], [y]) => x - y)) {
      // A pile that would stand inside the one before it stands on top of it.
      top = pile(a, own, along(year), z, 2, 1, last && along(year) - last < 2 * SPACE ? top : 0);
      last = along(year);
    }
    a.lines.push({ from: [0, 0.02, z], to: [last, 0.02, z] });
    a.labels.push({ text: part, detail: '', at: [-0.6, 0, z], weight: 100 + members.length });
  });
  const latest = Math.max(2045, ...all.map((s) => Math.min(2061, s.until ?? 0)));
  const front = ((rows.length - 1) / 2) * pitch + 1.8;
  for (let year = 2030; year <= latest + 2; year += 5) {
    a.labels.push({ text: String(year), detail: '', at: [along(year), 0, front], weight: 50 });
    a.lines.push({ from: [along(year), 0.01, -front + 0.8], to: [along(year), 0.01, front - 0.5] });
  }
  a.low = [-2, 0, -front];
  a.high = [along(latest + 2), 1, front];
  return framed(a, 0.4);
}

export function along(year: number): number {
  return (year - NOW) * YEAR_WIDTH;
}

/** One pile for each step, in the order of the plan, and one row for each wave. */
function waves(all: Solid[], plan: Plan | undefined): Arrangement {
  const a = blank(all);
  const members = new Map<number, number[]>();
  all.forEach((s, i) => s.step !== null && members.set(s.step, [...(members.get(s.step) ?? []), i]));
  const numbers = [...new Set((plan?.steps ?? []).filter((_, i) => members.has(i)).map((s) => s.wave))];
  const longest = Math.max(1, ...numbers.map((w) => plan!.steps.filter((s, i) => s.wave === w && members.has(i)).length));
  const pitch = SPACE + 0.35;
  numbers.forEach((wave, row) => {
    const z = (row - (numbers.length - 1) / 2) * 5.4;
    let column = 0;
    plan!.steps.forEach((s, i) => {
      if (s.wave === wave && members.has(i)) {
        pile(a, members.get(i)!, (column++ - (longest - 1) / 2) * pitch, z, 1, 3);
      }
    });
    const west = (-longest / 2) * pitch;
    const east = west + column * pitch;
    a.lines.push({ from: [west, 0.01, z + 2.1], to: [east, 0.01, z + 2.1] });
    a.labels.push({ text: `Wave ${wave}`, detail: '', at: [west, 0, z + 2.7], weight: 100 - row });
  });
  return framed(a, 1);
}

function blank(all: Solid[]): Arrangement {
  return { spots: all.map(() => ({ at: [0, -1, 0], up: UP, shown: false })), labels: [], lines: [], low: [0, 0, 0], high: [0, 1, 0] };
}

/** Stacks solids layer by layer and returns how high they came. */
function pile(a: Arrangement, members: number[], x: number, z: number, wide: number, deep: number, ground = 0): number {
  members.forEach((m, i) => {
    const layer = Math.floor(i / (wide * deep));
    const inLayer = i % (wide * deep);
    const at: Vec = [x + ((inLayer % wide) - (wide - 1) / 2) * SPACE, ground + 0.5 + layer * SPACE, z + ((deep - 1) / 2 - Math.floor(inLayer / wide)) * SPACE];
    a.spots[m] = { at, up: UP, shown: true };
  });
  return ground + Math.ceil(members.length / (wide * deep)) * SPACE;
}

/** Widens the frame until it holds everything that is shown. */
function framed(a: Arrangement, margin: number): Arrangement {
  const points = [a.low, a.high, ...a.spots.filter((s) => s.shown).map((s) => s.at)];
  const bound = (axis: number, pick: typeof Math.min) => points.reduce((m, p) => pick(m, p[axis]), points[0][axis]);
  a.low = [bound(0, Math.min) - margin, 0, bound(2, Math.min) - margin];
  a.high = [bound(0, Math.max) + margin, bound(1, Math.max) + margin, bound(2, Math.max) + margin];
  return a;
}
