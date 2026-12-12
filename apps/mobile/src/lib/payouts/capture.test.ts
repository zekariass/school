import { describe, expect, it } from 'vitest';

import { createCaptureLock } from './capture';

const fake = () => {
  const log: string[] = [];
  return {
    log,
    api: {
      prevent: async (key: string) => void log.push(`prevent:${key}`),
      allow: async (key: string) => void log.push(`allow:${key}`),
    },
  };
};

describe('the protection of the add-account sheet', () => {
  it('turns protection on before the sheet may open, and says so', async () => {
    const { api, log } = fake();
    const lock = createCaptureLock(api, 'k');
    expect(await lock.acquire()).toBe(true);
    expect(log).toEqual(['prevent:k']);
    expect(lock.isHeld()).toBe(true);
  });

  it('fails closed: when protection cannot be turned on the sheet does not open', async () => {
    const lock = createCaptureLock({ prevent: async () => Promise.reject(new Error('unavailable')), allow: async () => undefined }, 'k');
    expect(await lock.acquire()).toBe(false);
    expect(lock.isHeld()).toBe(false);
  });

  it('gives protection back once on close, and not at all when it was never taken', async () => {
    const { api, log } = fake();
    const lock = createCaptureLock(api, 'k');
    await lock.release();
    expect(log).toEqual([]);
    await lock.acquire();
    await lock.release();
    await lock.release();
    expect(log).toEqual(['prevent:k', 'allow:k']);
  });

  it('gives it back when the owner goes away, also when that happens while it is still being turned on', async () => {
    const { api, log } = fake();
    const lock = createCaptureLock(api, 'k');
    await lock.acquire();
    await lock.dispose();
    expect(log).toEqual(['prevent:k', 'allow:k']);

    const late = fake();
    let land: () => void = () => undefined;
    const slow = createCaptureLock({ prevent: () => new Promise<void>((resolve) => (land = resolve)), allow: late.api.allow }, 'k');
    const acquiring = slow.acquire();
    void slow.dispose();
    land();
    expect(await acquiring).toBe(false);
    expect(late.log).toEqual(['allow:k']);
    expect(slow.isHeld()).toBe(false);
  });

  it('can be used again after a second mount (React runs effects twice in development)', async () => {
    const { api } = fake();
    const lock = createCaptureLock(api, 'k');
    void lock.dispose();
    lock.revive();
    expect(await lock.acquire()).toBe(true);
  });

  it('survives a failing release (nothing more can be done)', async () => {
    const lock = createCaptureLock({ prevent: async () => undefined, allow: async () => Promise.reject(new Error('x')) }, 'k');
    await lock.acquire();
    await expect(lock.release()).resolves.toBeUndefined();
  });
});
