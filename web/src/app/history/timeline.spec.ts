import { expect, test } from 'vitest';
import { ticks } from './timeline';

test('the axis reaches the highest column in a few round steps', () => {
  expect(ticks(135)).toEqual([0, 50, 100, 150]);
  expect(ticks(3)).toEqual([0, 1, 2, 3]);
  expect(ticks(0)).toEqual([0, 1]);
  for (let n = 1; n < 3000; n += 7) {
    const all = ticks(n);
    expect(all.at(-1)).toBeGreaterThanOrEqual(n);
    expect(all.length).toBeLessThanOrEqual(6);
  }
});
