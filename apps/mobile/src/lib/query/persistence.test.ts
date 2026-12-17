import { readFileSync } from 'node:fs';
import { join } from 'node:path';

import { MutationObserver, QueryClient, defaultShouldDehydrateQuery, dehydrate, onlineManager } from '@tanstack/query-core';
import { afterEach, describe, expect, it } from 'vitest';

import { addressSaveOptions, saveAddressThrough } from '@/lib/home/address';

import { isPersistableQuery, shouldDehydrateMutation } from './persistence';

/** The family's address (or any typed text) is a canary: it must never reach what the persister writes to SQLite. */
const CANARY = 'Zz-Canary Street 99, Door 4 (persist canary)';

afterEach(() => onlineManager.setOnline(true));

const dehydrateLikeTheProvider = (client: QueryClient) =>
  dehydrate(client, {
    shouldDehydrateQuery: (query) => defaultShouldDehydrateQuery(query) && isPersistableQuery(query.queryKey),
    shouldDehydrateMutation,
  });

describe('what the persisted cache keeps of mutations', () => {
  it('keeps none: the default would keep a mutation paused offline together with its variables', async () => {
    onlineManager.setOnline(false);
    const client = new QueryClient();
    const observer = new MutationObserver(client, { mutationFn: async (text: string) => text });
    // A default (`online`) mutation started offline is paused, not failed: it waits with its variables for the network.
    void observer.mutate(CANARY).catch(() => undefined);
    await new Promise((resolve) => setTimeout(resolve, 5));
    expect(client.getMutationCache().getAll()[0]?.state.isPaused).toBe(true);
    // The default dehydration would write it (this is the hazard)...
    expect(JSON.stringify(dehydrate(client))).toContain('persist canary');
    // ...and the provider's does not.
    expect(dehydrateLikeTheProvider(client).mutations).toEqual([]);
    expect(JSON.stringify(dehydrateLikeTheProvider(client))).not.toContain('canary');
  });

  it('is wired into the provider (the provider cannot be rendered here, so the source is read)', () => {
    const source = readFileSync(join(__dirname, 'query-provider.tsx'), 'utf8');
    expect(source).toMatch(/shouldDehydrateMutation,/);
    expect(source).toMatch(/import \{ isPersistableQuery, shouldDehydrateMutation \} from '\.\/persistence'/);
  });

  it('is said once for the whole app: no mutation is resumed after a restart (none uses setMutationDefaults)', () => {
    expect(shouldDehydrateMutation()).toBe(false);
  });
});

describe('giving an address while offline', () => {
  it('fails at once, shows the error and leaves no address in anything the persister would write', async () => {
    onlineManager.setOnline(false);
    const client = new QueryClient();
    const observer = new MutationObserver(client, addressSaveOptions(async () => Promise.reject(new Error('no connection'))));
    const result = await saveAddressThrough({ run: (address) => observer.mutate(address), reset: () => observer.reset() }, CANARY);
    await new Promise((resolve) => setTimeout(resolve, 5));
    // Not paused: the call was made and failed, and the form has the error to show.
    expect(result).toMatchObject({ ok: false });
    expect(client.getMutationCache().getAll()).toEqual([]);
    expect(JSON.stringify(dehydrate(client))).not.toContain('canary');
    expect(JSON.stringify(dehydrateLikeTheProvider(client))).not.toContain('canary');
  });

  it('even a save that is still in flight offline is not written (the provider drops every mutation)', async () => {
    const client = new QueryClient();
    const observer = new MutationObserver(client, addressSaveOptions(() => new Promise(() => undefined)));
    void observer.mutate(CANARY);
    await new Promise((resolve) => setTimeout(resolve, 5));
    expect(client.getMutationCache().getAll()).toHaveLength(1);
    expect(JSON.stringify(dehydrateLikeTheProvider(client))).not.toContain('canary');
  });

  it('does not wait for the network (networkMode always)', () => {
    expect(addressSaveOptions(async () => undefined).networkMode).toBe('always');
  });
});
