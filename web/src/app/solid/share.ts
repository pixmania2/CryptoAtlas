import { Verdict } from '../model';
import { VERDICTS } from '../words';

export const MOST = 160;

/** How many solids stand for these findings: one each, or fewer when there are too many to draw. A verdict that occurs keeps at least one. */
export function share(counts: Record<Verdict, number>, most = MOST): Record<Verdict, number> {
  const all = VERDICTS.reduce((n, v) => n + (counts[v] ?? 0), 0);
  const each = Math.max(1, all / most);
  return Object.fromEntries(VERDICTS.map((v) => [v, counts[v] ? Math.max(1, Math.round(counts[v] / each)) : 0])) as Record<Verdict, number>;
}
