import { describe, expect, it } from 'vitest';

import { attemptFor } from './attempt';

describe('the key of a create', () => {
  let n = 0;
  const make = () => `key-${(n += 1)}`;

  it('is kept while the same body is retried and renewed when the body changes', () => {
    const first = attemptFor(null, { a: 1 }, make);
    expect(attemptFor(first, { a: 1 }, make)).toBe(first);
    const second = attemptFor(first, { a: 2 }, make);
    expect(second.key).not.toBe(first.key);
    expect(attemptFor(null, { a: 2 }, make).key).not.toBe(second.key);
  });

  it('holds nothing of the body', () => {
    expect(attemptFor(null, { firstName: 'Sara' }, () => 'random').key).toBe('random');
  });
});
