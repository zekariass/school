import { MutationObserver, QueryClient } from '@tanstack/query-core';
import { describe, expect, it } from 'vitest';

import { reviewSendOptions, sendThrough } from './send';

/** The words of a review are a canary: they must never be found in the client's caches once the sheet's call has finished. */
const CANARY = 'Zz-Canary words of a review (canary)';

const settle = () => new Promise((resolve) => setTimeout(resolve, 5));
const everything = (client: QueryClient) => JSON.stringify([client.getMutationCache().getAll().map((mutation) => mutation.state), client.getQueryCache().getAll().map((query) => query.state)]);

describe('sending a review', () => {
  const run = async (call: (text: string) => Promise<unknown>) => {
    const client = new QueryClient();
    const observer = new MutationObserver(client, reviewSendOptions(call));
    // As the sheet does: the mutation's `mutateAsync` and `reset`, and the words as the variable.
    const result = await sendThrough({ run: (text: string) => observer.mutate(text), reset: () => observer.reset() }, CANARY);
    await settle();
    return { client, result };
  };

  it('leaves nothing in either cache after a success', async () => {
    const { client, result } = await run(async () => ({ id: 'r1', rating: 5 }));
    expect(result).toEqual({ ok: true, data: { id: 'r1', rating: 5 } });
    expect(client.getMutationCache().getAll()).toEqual([]);
    expect(client.getQueryCache().getAll()).toEqual([]);
    expect(everything(client)).not.toContain('anary');
  });

  it('leaves nothing either after a failure, and hands the error back to be shown', async () => {
    const refused = new Error('refused');
    const { client, result } = await run(async () => Promise.reject(refused));
    expect(result).toEqual({ ok: false, error: refused });
    expect(client.getMutationCache().getAll()).toEqual([]);
    expect(everything(client)).not.toContain('anary');
  });

  it('leaves nothing when the error echoes the words', async () => {
    const { client, result } = await run(async (text) => Promise.reject(new Error(`bad: ${text}`)));
    expect(result.ok).toBe(false);
    expect(client.getMutationCache().getAll()).toEqual([]);
    expect(everything(client)).not.toContain('anary');
  });

  it('is never retried and never kept (gcTime 0)', () => {
    const options = reviewSendOptions(async () => ({}));
    expect(options.gcTime).toBe(0);
    expect(options.retry).toBe(false);
  });

  it('does not pause offline: it fails at once instead of waiting with the words in the mutation cache', () => {
    expect(reviewSendOptions(async () => ({})).networkMode).toBe('always');
  });
});
