import { readFileSync } from 'node:fs';
import { join } from 'node:path';

import { QueryClient } from '@tanstack/query-core';
import { describe, expect, it } from 'vitest';

import { isPersistableQuery } from '@/lib/query/persistence';
import { TUTORING_ROOT, isPersistableTutoringQuery } from '@/lib/tutoring/keys';

import { REVIEWS_GC_MS, REVIEWS_MAX_PAGES, REVIEWS_PAGE, nextReviewPage, rvk } from './keys';

const TUTOR = '3f9c2a10-1d2e-4b7a-9c11-0a1b2c3d4e5f';

describe('the queries of reviews', () => {
  const keys = [rvk.root, rvk.profile(TUTOR), rvk.tutor, rvk.probe];

  it('all sit under the memory-only tutoring root', () => {
    for (const key of keys) expect(key[0]).toBe(TUTORING_ROOT);
    for (const key of keys.slice(1)) expect(key.slice(0, 2)).toEqual(rvk.root);
  });

  it('are never written to the persisted cache (the words of a review and of a reply, the tutor\'s own list)', () => {
    for (const key of keys) {
      expect(isPersistableTutoringQuery(key)).toBe(false);
      expect(isPersistableQuery(key)).toBe(false);
    }
  });

  it('leave the other roots alone', () => {
    expect(isPersistableTutoringQuery(['notifications', 'list'])).toBe(true);
  });

  it('hold ids and nothing else (no words, no name, no rating)', () => {
    expect(JSON.stringify(rvk.profile(TUTOR))).toBe(JSON.stringify(['tutoring', 'reviews', 'profile', TUTOR]));
    expect(JSON.stringify([rvk.tutor, rvk.probe])).not.toMatch(/\d\.\d|rating|text|name/i);
  });

  it('are removed from memory at sign-out with the rest of the tutoring root', () => {
    const client = new QueryClient();
    client.setQueryData(rvk.profile(TUTOR), { pages: [{ items: [{ body: 'a canary review' }] }] });
    client.setQueryData(rvk.tutor, { pages: [] });
    client.setQueryData(['notifications', 'list'], { keep: true });
    // What `clearTutoringMemory` does to the client (it is imported nowhere here: its module needs the app's query client).
    expect(readFileSync(join(__dirname, '..', 'tutoring', 'runtime.ts'), 'utf8')).toMatch(/client\.removeQueries\(\{ queryKey: \[TUTORING_ROOT\] \}\)/);
    client.removeQueries({ queryKey: [TUTORING_ROOT] });
    expect(client.getQueryCache().getAll().map((query) => query.queryKey[0])).toEqual(['notifications']);
    expect(JSON.stringify(client.getQueryCache().getAll().map((query) => query.state.data))).not.toContain('canary');
  });

  it('are short-lived and read in bounded pages', () => {
    expect(REVIEWS_GC_MS).toBeLessThanOrEqual(5 * 60_000);
    expect(REVIEWS_PAGE).toBeLessThanOrEqual(20);
    expect(nextReviewPage({ nextCursor: 'c' }, 1)).toBe('c');
    expect(nextReviewPage({ nextCursor: 'c' }, REVIEWS_MAX_PAGES)).toBeUndefined();
    expect(nextReviewPage({}, 1)).toBeUndefined();
  });
});
