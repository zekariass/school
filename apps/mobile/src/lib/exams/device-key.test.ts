import { describe, expect, it } from 'vitest';

import { DEVICE_KEY_BYTES, DEVICE_KEY_PATTERN, createDeviceKeys, deviceKeyFromBytes, deviceKeyName, isDeviceKey, type KeyStore } from './device-key';

const SITTING = '0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b';
const USER = '0198a1b2-0000-7000-8000-000000000001';
const OTHER = '0198a1b2-0000-7000-8000-000000000002';

function memoryStore() {
  const values = new Map<string, string>();
  const calls = { get: 0, set: 0, delete: 0 };
  const store: KeyStore = {
    get: async (name) => {
      calls.get += 1;
      return values.get(name) ?? null;
    },
    set: async (name, value) => {
      calls.set += 1;
      values.set(name, value);
    },
    delete: async (name) => {
      calls.delete += 1;
      values.delete(name);
    },
  };
  return { store, values, calls };
}

const counting = () => {
  let n = 0;
  return (count: number) => {
    n += 1;
    return Uint8Array.from({ length: count }, (_, index) => (n * 31 + index) % 256);
  };
};

describe("a device key (the API's shape: 16 to 100 of A-Z a-z 0-9 - _)", () => {
  it('is hex of random bytes and fits the pattern', () => {
    const key = deviceKeyFromBytes(Uint8Array.from({ length: DEVICE_KEY_BYTES }, (_, index) => index * 7));
    expect(key).toHaveLength(DEVICE_KEY_BYTES * 2);
    expect(key).toMatch(DEVICE_KEY_PATTERN);
    expect(isDeviceKey(key)).toBe(true);
  });

  it('refuses too few bytes and a value of the wrong shape', () => {
    expect(() => deviceKeyFromBytes(new Uint8Array(8))).toThrow();
    for (const bad of ['', 'short', 'x'.repeat(101), 'has space has space ', 'ünïcödé-ünïcödé-ünï', null, 5]) expect(isDeviceKey(bad)).toBe(false);
  });

  it('is stored under a name made of the two ids only (and refuses anything that is not a UUID)', () => {
    expect(deviceKeyName(USER, SITTING)).toBe(`school.exam.${USER}.${SITTING}`);
    expect(deviceKeyName(USER, SITTING.toUpperCase())).toBe(`school.exam.${USER}.${SITTING}`);
    expect(() => deviceKeyName(USER, '../secrets')).toThrow();
    expect(() => deviceKeyName('', SITTING)).toThrow();
    expect(deviceKeyName(USER, SITTING)).toMatch(/^[A-Za-z0-9._-]+$/);
  });
});

describe("the sitting's key in secure storage", () => {
  it('is made once, stored, and found again', async () => {
    const { store, values, calls } = memoryStore();
    const keys = createDeviceKeys(store, counting());
    const first = await keys.forSitting(USER, SITTING);
    expect(isDeviceKey(first)).toBe(true);
    expect(values.get(deviceKeyName(USER, SITTING))).toBe(first);
    expect(await keys.forSitting(USER, SITTING)).toBe(first);
    expect(calls.set).toBe(1);
  });

  it('is one key when it is asked for twice at once', async () => {
    const { store, calls } = memoryStore();
    const keys = createDeviceKeys(store, counting());
    const [a, b] = await Promise.all([keys.forSitting(USER, SITTING), keys.forSitting(USER, SITTING)]);
    expect(a).toBe(b);
    expect(calls.set).toBe(1);
  });

  it('is not shared between two accounts on one phone', async () => {
    const { store } = memoryStore();
    const keys = createDeviceKeys(store, counting());
    const mine = await keys.forSitting(USER, SITTING);
    const theirs = await keys.forSitting(OTHER, SITTING);
    expect(theirs).not.toBe(mine);
    await keys.discard(OTHER, SITTING);
    expect(await keys.forSitting(USER, SITTING)).toBe(mine);
  });

  it('is different for another sitting', async () => {
    const { store } = memoryStore();
    const keys = createDeviceKeys(store, counting());
    expect(await keys.forSitting(USER, SITTING)).not.toBe(await keys.forSitting(USER, '0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5c'));
  });

  it('replaces a stored value of the wrong shape', async () => {
    const { store, values } = memoryStore();
    values.set(deviceKeyName(USER, SITTING), 'broken');
    const key = await createDeviceKeys(store, counting()).forSitting(USER, SITTING);
    expect(isDeviceKey(key)).toBe(true);
    expect(values.get(deviceKeyName(USER, SITTING))).toBe(key);
  });

  it('is deleted when the attempt ends, and a later start makes a new one', async () => {
    const { store, values } = memoryStore();
    const keys = createDeviceKeys(store, counting());
    const first = await keys.forSitting(USER, SITTING);
    await keys.discard(USER, SITTING);
    expect(values.size).toBe(0);
    await keys.discard(USER, SITTING); // nothing there: harmless
    expect(await keys.forSitting(USER, SITTING)).not.toBe(first);
  });
});
