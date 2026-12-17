import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { ANDROID_GRACE_MS } from '@/lib/media/share-cache';

import { deviceShareDeps, purgeSharedFiles } from './share-device';

/** The cache folder as a set of file uris; the native modules are replaced, so only the clean-up rules are under test. */
const disk = vi.hoisted(() => new Set<string>());
const platform = vi.hoisted(() => ({ OS: 'android' }));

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
    static async downloadFileAsync(_url: string, to: File) {
      disk.add(to.uri);
      return to;
    }
    get exists() {
      return disk.has(this.uri);
    }
    delete() {
      disk.delete(this.uri);
    }
  }
  return { Directory, File, Paths: { cache: 'file:///cache' } };
});
vi.mock('expo-sharing', () => ({ isAvailableAsync: async () => true, shareAsync: async () => {} }));
vi.mock('react-native', () => ({ Platform: platform }));
vi.mock('./requests', () => ({ fetchPdfLink: async () => 'https://files.test/signed' }));

const deps = deviceShareDeps('Document');
const download = (name: string) => deps.download('https://files.test/signed', name);

describe('a report card PDF in the cache', () => {
  beforeEach(() => {
    platform.OS = 'android';
    vi.useFakeTimers();
  });
  afterEach(() => {
    purgeSharedFiles();
    vi.useRealTimers();
  });

  it('on Android removes only its own file after the grace period, never a later share', async () => {
    const first = await download('TR-000001.pdf');
    await deps.dispose(first);
    vi.advanceTimersByTime(ANDROID_GRACE_MS - 1_000);
    const second = await download('TR-000002.pdf');
    vi.advanceTimersByTime(1_000);
    expect([...disk]).toEqual([second]);
  });

  it('keeps a document that is shared again within the grace period', async () => {
    const uri = await download('TR-000001.pdf');
    await deps.dispose(uri);
    vi.advanceTimersByTime(ANDROID_GRACE_MS - 1_000);
    await download('TR-000001.pdf');
    vi.advanceTimersByTime(ANDROID_GRACE_MS);
    expect(disk.has(uri)).toBe(true);
  });

  it('on iOS removes the file as soon as the sheet closes', async () => {
    platform.OS = 'ios';
    await deps.dispose(await download('TR-000001.pdf'));
    expect(disk.size).toBe(0);
  });

  it('purges everything at once (app start, sign-out, session end)', async () => {
    await deps.dispose(await download('TR-000001.pdf'));
    await download('TR-000002.pdf');
    purgeSharedFiles();
    expect(disk.size).toBe(0);
    expect(vi.getTimerCount()).toBe(0);
  });
});
