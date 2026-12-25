import { describe, expect, it } from 'vitest';
import { share } from './share';

describe('share', () => {
  it('draws every finding when they fit', () => {
    const counts = { WEAK: 18, QUANTUM: 56, WITHDRAWN: 9, UNKNOWN: 5, OK: 47 };
    expect(share(counts)).toEqual(counts);
  });

  it('keeps the proportions of a large project and never loses a verdict', () => {
    const drawn = share({ WEAK: 1, QUANTUM: 8000, WITHDRAWN: 0, UNKNOWN: 0, OK: 8000 }, 160);
    expect(drawn).toEqual({ WEAK: 1, QUANTUM: 80, WITHDRAWN: 0, UNKNOWN: 0, OK: 80 });
  });
});
