import { Verdict } from '../model';
import { Exposure, Plan } from '../risk/model';
import { Solid, VIEWS, along, arrange, onMap, radius, solids, territories } from './arrange';

function solid(id: string, part: string, verdict: Verdict, until: number | null = null, step: number | null = null): Solid {
  return { id, algorithm: 'RSA', part, verdict, path: 'A.java', line: 1, until, step, fixed: step === null ? null : step + 1 };
}

const ALL: Solid[] = [
  ...Array.from({ length: 12 }, (_, i) => solid(`q${i}`, 'pay', 'QUANTUM', 2047, 0)),
  ...Array.from({ length: 6 }, (_, i) => solid(`w${i}`, 'mail', 'WEAK', null, 1)),
  ...Array.from({ length: 4 }, (_, i) => solid(`o${i}`, 'mail', 'OK')),
];
const PLAN = { steps: [{ wave: 1, end: 1, findings: [] }, { wave: 2, end: 2, findings: [] }] } as unknown as Plan;

describe('arrange', () => {
  it('never puts two solids in the same place', () => {
    for (const view of VIEWS) {
      const shown = arrange(view, ALL, PLAN).spots.filter((s) => s.shown).map((s) => s.at);
      for (let i = 0; i < shown.length; i++) {
        for (let j = 0; j < i; j++) {
          expect(Math.hypot(...shown[i].map((x, axis) => x - shown[j][axis])), view).toBeGreaterThan(0.8);
        }
      }
    }
  });

  it('shows everything on the globe, the map and by kind, and only what matters elsewhere', () => {
    const shown = VIEWS.map((v) => arrange(v, ALL, PLAN).spots.filter((s) => s.shown).length);
    expect(shown).toEqual([22, 22, 22, 12, 18]);
  });

  it('keeps every solid inside the frame', () => {
    for (const view of VIEWS) {
      const a = arrange(view, ALL, PLAN);
      for (const s of a.spots.filter((x) => x.shown)) {
        s.at.forEach((x, axis) => {
          expect(x, view).toBeGreaterThanOrEqual(a.low[axis] - 0.01);
          expect(x, view).toBeLessThanOrEqual(a.high[axis] + 0.51);
        });
      }
    }
  });

  it('gives each part a territory as large as its share, with its own solids inside', () => {
    const all = territories(ALL);
    expect(all.map((t) => [t.part, t.count])).toEqual([['pay', 12], ['mail', 10]]);
    expect(all[0].west).toBe(-Math.PI);
    expect(all[1].east).toBe(Math.PI);
    const border = onMap(all[0].east, 0, radius(ALL.length))[0];
    arrange('map', ALL).spots.forEach((s, i) => expect(s.at[0] < border).toBe(ALL[i].part === 'pay'));
  });

  it('stands on the year until which it matters', () => {
    const spots = arrange('time', ALL).spots.slice(0, 12);
    expect(spots.reduce((sum, s) => sum + s.at[0], 0) / 12).toBeCloseTo(along(2047));
  });

  it('stacks piles of one part that end in neighbouring years', () => {
    const close = [2040, 2041, 2042].flatMap((y) => [0, 1, 2].map((i) => solid(`${y}-${i}`, 'pay', 'QUANTUM', y)));
    const at = arrange('time', close).spots.map((s) => s.at);
    at.forEach((a, i) => at.slice(0, i).forEach((b) => expect(Math.hypot(a[0] - b[0], a[1] - b[1], a[2] - b[2])).toBeGreaterThan(0.8)));
    expect(at[8][0]).toBeGreaterThan(at[2][0]);
  });

  it('copes with nothing at all', () => {
    for (const view of VIEWS) {
      expect(arrange(view, []).spots).toEqual([]);
    }
  });
});

describe('solids', () => {
  it('joins findings with the last year of their scores and with their step', () => {
    const row = { id: 'CA-1', algorithm: 'RSA', part: 'pay', verdict: 'QUANTUM', path: 'A.java', line: 3 } as never;
    const exposure = {
      rows: [
        { part: '1/pay', algorithm: 'RSA', threat: 'READ_LATER', until: 2047 },
        { part: '1/pay', algorithm: 'RSA', threat: 'FORGED_LATER', until: 2033 },
        { part: '1/pay', algorithm: 'RSA', threat: 'WEAK_TODAY', until: null },
      ],
    } as unknown as Exposure;
    const plan = { steps: [{ end: 0.5, findings: ['7/CA-1'] }] } as unknown as Plan;
    expect(solids([row], exposure, plan)[0]).toMatchObject({ until: 2047, step: 0, fixed: 0.5 });
    expect(solids([row], undefined, undefined)[0]).toMatchObject({ until: null, step: null, fixed: null });
  });
});
