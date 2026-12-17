import { QueryClient } from '@tanstack/query-core';
import { describe, expect, it } from 'vitest';

import { isPersistableQuery } from '@/lib/query/persistence';
import { TUTORING_ROOT, isPersistableTutoringQuery } from '@/lib/tutoring/keys';
import { readFileSync } from 'node:fs';
import { join } from 'node:path';

import { PAYOUT_MAX_PAGES, nextPayoutPage, pyk } from './keys';

describe('payout query keys', () => {
  const all = Object.values(pyk);

  it('live under the memory-only tutoring root, so none is ever written to the phone', () => {
    for (const key of all) {
      expect(key[0]).toBe('tutoring');
      expect(isPersistableTutoringQuery(key)).toBe(false);
      expect(isPersistableQuery(key)).toBe(false);
    }
  });

  it('are plain constants: nothing the person typed (an amount, a number, a name) can be part of a key', () => {
    for (const key of all) expect(key.every((part) => typeof part === 'string')).toBe(true);
    expect(JSON.stringify(all)).not.toMatch(/amount|number|holder|text/i);
  });

  it('are all removed with the rest of the tutoring memory at sign-out (cache canary)', () => {
    const client = new QueryClient();
    for (const key of all) client.setQueryData(key, { accountMasked: '****9999', holderName: 'Zz Canary Holder', amountMinor: 123456 });
    expect(client.getQueryCache().getAll()).toHaveLength(all.length);
    // What `clearTutoringMemory` does to the cache: it removes everything under the tutoring root.
    client.removeQueries({ queryKey: [TUTORING_ROOT] });
    expect(client.getQueryCache().getAll()).toEqual([]);
    const runtime = readFileSync(join(__dirname, '..', 'tutoring', 'runtime.ts'), 'utf8');
    expect(runtime).toMatch(/client\.removeQueries\(\{ queryKey: \[TUTORING_ROOT\] \}\)/);
    const session = readFileSync(join(__dirname, '..', 'session', 'session-provider.tsx'), 'utf8');
    expect(session.match(/clearTutoringMemory\(queryClient\)/g)).toHaveLength(2);
  });

  it('pages the requests with the API cursor and stops at the page limit', () => {
    expect(nextPayoutPage({ nextCursor: 'c1' }, 1)).toBe('c1');
    expect(nextPayoutPage({ nextCursor: '' }, 1)).toBeUndefined();
    expect(nextPayoutPage({}, 1)).toBeUndefined();
    expect(nextPayoutPage({ nextCursor: 'c' }, PAYOUT_MAX_PAGES)).toBeUndefined();
  });
});
