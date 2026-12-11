import { MutationObserver, QueryClient } from '@tanstack/query-core';
import { describe, expect, it } from 'vitest';

import { ADDRESS_SHOWN_MS, addressReadOptions, addressSaveOptions, dropsAddressIn, saveAddressThrough, shownForMs, toShown } from './address';

/** The address is a canary: it must never be found in the client's caches after the reveal component has copied it and reset. */
const CANARY = 'Zz-Canary Street 99, Door 4 (address canary)';

const settle = () => new Promise((resolve) => setTimeout(resolve, 5));
const everything = (client: QueryClient) => JSON.stringify([client.getMutationCache().getAll().map((mutation) => mutation.state), client.getQueryCache().getAll().map((query) => query.state)]);

describe('reading an address', () => {
  it('leaves nothing in the query cache or the mutation cache once the answer is copied and the mutation reset', async () => {
    const client = new QueryClient();
    const observer = new MutationObserver(client, addressReadOptions(async () => ({ address: CANARY, requestId: 'r', readableUntil: '2026-12-20T00:00:00Z', requesterName: 'Hana' })));
    let copy: string | undefined;
    await observer.mutate(undefined).then((answer) => {
      copy = toShown(answer)?.address;
    });
    // While the component is mounted the mutation is observed; the component copies the answer and resets, like `address-reveal.tsx`.
    observer.reset();
    expect(copy).toBe(CANARY);
    // `gcTime: 0` removes the unobserved mutation on the next tick.
    await settle();
    expect(client.getMutationCache().getAll()).toEqual([]);
    expect(client.getQueryCache().getAll()).toEqual([]);
    expect(everything(client)).not.toContain('anary');
    expect(everything(client)).not.toContain('Hana');
  });

  it('leaves nothing either when the read fails', async () => {
    const client = new QueryClient();
    const observer = new MutationObserver(client, addressReadOptions(async () => Promise.reject(new Error('refused'))));
    await observer.mutate(undefined).catch(() => undefined);
    observer.reset();
    await settle();
    expect(client.getMutationCache().getAll()).toEqual([]);
  });

  it('never retries and never keeps a mutation', () => {
    const options = addressReadOptions(async () => ({}));
    expect(options.gcTime).toBe(0);
    expect(options.retry).toBe(false);
  });

  it('shows nothing for an answer without an address and carries the requesting adult\'s name only when sent', () => {
    expect(toShown({})).toBeNull();
    expect(toShown({ address: 'A street 1' })).toEqual({ address: 'A street 1', requesterName: undefined, readableUntil: undefined });
    expect(toShown({ address: 'A street 1', requesterName: 'Hana', readableUntil: '2026-12-20T00:00:00Z' })?.requesterName).toBe('Hana');
  });

  it('shows an address for two minutes at most, less when its window closes sooner', () => {
    const now = Date.parse('2026-12-10T10:00:00Z');
    expect(shownForMs(undefined, now)).toBe(ADDRESS_SHOWN_MS);
    expect(ADDRESS_SHOWN_MS).toBe(2 * 60_000);
    expect(shownForMs('2026-12-20T00:00:00Z', now)).toBe(ADDRESS_SHOWN_MS);
    expect(shownForMs('2026-12-10T10:00:30Z', now)).toBe(30_000);
    expect(shownForMs('2026-12-10T09:00:00Z', now)).toBe(0);
  });

  it('drops a shown address whenever the app is not in the foreground (the task switcher takes a picture of the screen)', () => {
    expect(dropsAddressIn('active')).toBe(false);
    expect(dropsAddressIn('background')).toBe(true);
    expect(dropsAddressIn('inactive')).toBe(true);
  });
});

describe('giving an address', () => {
  const run = async (put: (address: string) => Promise<unknown>) => {
    const client = new QueryClient();
    const observer = new MutationObserver(client, addressSaveOptions(put));
    // As the form does: the mutation's `mutate` and `reset`, and the typed address as its variable.
    const result = await saveAddressThrough({ run: (address) => observer.mutate(address), reset: () => observer.reset() }, CANARY);
    await settle();
    return { client, result };
  };
  const nothingKept = (client: QueryClient) => {
    expect(client.getMutationCache().getAll()).toEqual([]);
    expect(client.getQueryCache().getAll()).toEqual([]);
    expect(everything(client)).not.toContain('anary');
  };

  it('leaves no address in the mutation cache after a success', async () => {
    const sent: string[] = [];
    const { client, result } = await run(async (address) => void sent.push(address));
    expect(result).toEqual({ ok: true });
    expect(sent).toEqual([CANARY]);
    nothingKept(client);
  });

  it('leaves no address and no error in the mutation cache after a failure, and hands the error back to the form', async () => {
    const failure = new Error('refused');
    const { client, result } = await run(async () => {
      throw failure;
    });
    expect(result).toEqual({ ok: false, error: failure });
    nothingKept(client);
  });

  it('leaves no address even when the server\'s own error echoes it (the form keeps only the error to show)', async () => {
    const { client } = await run(async () => {
      throw new Error(`bad address ${CANARY}`);
    });
    nothingKept(client);
  });

  it('is a mutation that is dropped at once and never retried', () => {
    const options = addressSaveOptions(async () => undefined);
    expect(options.gcTime).toBe(0);
    expect(options.retry).toBe(false);
  });
});
