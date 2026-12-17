import { describe, expect, it } from 'vitest';

import { OFFLINE_IDENTITY_KEY, parseOfflineIdentity, toOfflineIdentity } from '@/lib/session/offline-identity';

import { sealedKeyValue, type KeyValueStore } from './sealed-kv';
import { isSealed } from './sealer';
import { testCipher } from './test-cipher';

function memoryKv() {
  const map = new Map<string, string>();
  const store: KeyValueStore = {
    async getItem(key) {
      return map.get(key) ?? null;
    },
    async setItem(key, value) {
      map.set(key, value);
    },
    async removeItem(key) {
      map.delete(key);
    },
  };
  return { map, store };
}

const NOW = 1_800_000_000_000;
const me = {
  id: '00000000-0000-4000-8000-000000000001',
  displayName: 'Tigist Alemu',
  roleAssignments: [{ roleCode: 'SCHOOL_ADMIN' }],
  memberships: [{ type: 'TEACHER' }],
} as never;

describe('the sealed kv store (remembered profile, persisted query cache)', () => {
  it('writes the remembered profile sealed: no name or role code on the disk, and it reads back', async () => {
    const { map, store } = memoryKv();
    const keys = testCipher();
    const kv = sealedKeyValue(store, keys.sealer, { clearValues: 'convert' });
    await kv.setItem(OFFLINE_IDENTITY_KEY, JSON.stringify(toOfflineIdentity(me, NOW)));
    const disk = map.get(OFFLINE_IDENTITY_KEY)!;
    expect(isSealed(disk)).toBe(true);
    for (const secret of ['Tigist', 'SCHOOL_ADMIN', 'TEACHER']) expect(disk).not.toContain(secret);
    expect(parseOfflineIdentity(await kv.getItem(OFFLINE_IDENTITY_KEY), NOW)?.me.displayName).toBe('Tigist Alemu');
  });

  it('converts a profile an earlier build wrote in the clear (a teacher who updates offline still opens the app)', async () => {
    const { map, store } = memoryKv();
    const clear = JSON.stringify(toOfflineIdentity(me, NOW));
    map.set(OFFLINE_IDENTITY_KEY, clear);
    const kv = sealedKeyValue(store, testCipher().sealer, { clearValues: 'convert' });
    expect(await kv.getItem(OFFLINE_IDENTITY_KEY)).toBe(clear);
    expect(isSealed(map.get(OFFLINE_IDENTITY_KEY))).toBe(true);
    expect(map.get(OFFLINE_IDENTITY_KEY)).not.toContain('Tigist');
    expect(await kv.getItem(OFFLINE_IDENTITY_KEY)).toBe(clear);
  });

  it('drops a clear query cache of an earlier build (it is fetched again)', async () => {
    const { map, store } = memoryKv();
    map.set('school.queryCache', '{"clientState":{}}');
    const kv = sealedKeyValue(store, testCipher().sealer, { clearValues: 'drop' });
    expect(await kv.getItem('school.queryCache')).toBeNull();
    expect(map.has('school.queryCache')).toBe(false);
  });

  it('after the key is shredded the value reads as absent and is removed; a value moved to another key does not open', async () => {
    const { map, store } = memoryKv();
    const keys = testCipher();
    const kv = sealedKeyValue(store, keys.sealer, { clearValues: 'convert' });
    await kv.setItem('a', 'one');
    map.set('b', map.get('a')!);
    expect(await kv.getItem('b')).toBeNull();
    expect(map.has('b')).toBe(false);
    keys.lose();
    expect(await kv.getItem('a')).toBeNull();
    expect(map.size).toBe(0);
  });

  it('when the keystore cannot be read, reading throws and keeps the value', async () => {
    const { map, store } = memoryKv();
    const keys = testCipher();
    const kv = sealedKeyValue(store, keys.sealer, { clearValues: 'convert' });
    await kv.setItem('a', 'one');
    keys.fail();
    await expect(kv.getItem('a')).rejects.toThrow();
    expect(map.has('a')).toBe(true);
    await kv.removeItem('a');
    expect(map.has('a')).toBe(false);
  });
});
