import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { ANDROID_GRACE_MS } from '@/lib/media/share-cache';

import { deviceReceiptShareDeps, purgeSharedReceipts } from './receipt-share-device';

/** The cache folder as a set of file uris; the native modules are replaced, so only the clean-up rules are under test. */
const disk = vi.hoisted(() => new Set<string>());

vi.mock('expo-file-system', () => {
  const join = (parts: unknown[]) => parts.map((part) => (typeof part === 'string' ? part : (part as { uri: string }).uri)).join('/');
  class Directory {
    uri: string;
    constructor(...parts: unknown[]) {
      this.uri = join(parts);
    }
    get exists() {
      return [...disk].some((uri) => uri.startsWith(`${this.uri}/`));
    }
    create() {}
    delete() {
      for (const uri of [...disk]) if (uri.startsWith(`${this.uri}/`)) disk.delete(uri);
    }
  }
  class File {
    uri: string;
    constructor(...parts: unknown[]) {
      this.uri = join(parts);
    }
    get exists() {
      return disk.has(this.uri);
    }
    create() {
      disk.add(this.uri);
    }
    async write() {}
    delete() {
      disk.delete(this.uri);
    }
  }
  return { Directory, File, Paths: { cache: 'file:///cache' } };
});
vi.mock('expo-sharing', () => ({ isAvailableAsync: async () => true, shareAsync: async () => {} }));
vi.mock('react-native', () => ({ Platform: { OS: 'android' } }));
vi.mock('./requests', () => ({ fetchReceiptPdf: async () => new ArrayBuffer(1) }));

const deps = deviceReceiptShareDeps('Receipt');
const save = (name: string) => deps.save(new ArrayBuffer(1), name);

describe('the receipt PDF in the cache on Android', () => {
  beforeEach(() => {
    vi.useFakeTimers();
  });
  afterEach(() => {
    purgeSharedReceipts();
    vi.useRealTimers();
  });

  it('removes only its own file after the grace period, never a later share', async () => {
    const first = await save('receipt-1.pdf');
    await deps.dispose(first);
    vi.advanceTimersByTime(ANDROID_GRACE_MS - 1_000);
    const second = await save('receipt-2.pdf');
    vi.advanceTimersByTime(1_000);
    expect([...disk]).toEqual([second]);
    await deps.dispose(second);
    expect(disk.has(second)).toBe(true);
    vi.advanceTimersByTime(ANDROID_GRACE_MS);
    expect(disk.size).toBe(0);
  });

  it('keeps a receipt that is shared again within the grace period', async () => {
    const uri = await save('receipt-1.pdf');
    await deps.dispose(uri);
    vi.advanceTimersByTime(ANDROID_GRACE_MS - 1_000);
    await save('receipt-1.pdf');
    vi.advanceTimersByTime(ANDROID_GRACE_MS);
    expect(disk.has(uri)).toBe(true);
  });

  it('purges everything at once (app start, sign-out, session end)', async () => {
    await deps.dispose(await save('receipt-1.pdf'));
    await save('receipt-2.pdf');
    purgeSharedReceipts();
    expect(disk.size).toBe(0);
    expect(vi.getTimerCount()).toBe(0);
  });
});
