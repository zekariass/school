/// <reference types="node" />
import { readFileSync, readdirSync } from 'node:fs';
import { join } from 'node:path';

import { describe, expect, it } from 'vitest';

/**
 * U-55: the device wiring (which cannot run in vitest: it needs `expo-crypto` and the keychain) keeps every store that holds
 * a child's or a teacher's data on the sealed path, and the wipe shreds the key. Read from the sources, like the privacy scans.
 */
const SRC = join(__dirname, '..', '..');
const read = (...parts: string[]) => readFileSync(join(SRC, ...parts), 'utf8');

describe('what the phone keeps on its disk is sealed (U-55)', () => {
  it('the outbox and the offline cache are built with the device sealer, and nowhere else', () => {
    expect(read('lib', 'sync', 'runtime.ts')).toMatch(/sqlOutboxStorage\(getDatabase, dataSealer\)/);
    expect(read('lib', 'offline', 'runtime.ts')).toMatch(/sqlCacheStorage\(getDatabase, dataSealer\)/);
  });

  it('the remembered profile is written only through the sealed store, and the persisted query cache is sealed', () => {
    const session = read('lib', 'session', 'session-provider.tsx');
    expect(session).toMatch(/offlineIdentityStorage\.setItem\(OFFLINE_IDENTITY_KEY/);
    expect(session).toMatch(/offlineIdentityStorage\.getItem\(OFFLINE_IDENTITY_KEY\)/);
    expect(session).not.toMatch(/(saveQuietly|kv\.setItem)\(OFFLINE_IDENTITY_KEY/);
    expect(session).not.toMatch(/kv\.getItem\(OFFLINE_IDENTITY_KEY/);
    expect(read('lib', 'session', 'offline-identity-storage.ts')).toMatch(/sealedKeyValue\(kv, dataSealer, \{ clearValues: 'convert' \}\)/);
    expect(read('lib', 'query', 'query-client.ts')).toMatch(/storage: sealedKeyValue\(kv, dataSealer, \{ clearValues: 'drop' \}\)/);
  });

  it('sign-out and the end of a session clear the rows and shred the key in the same wipe', () => {
    const runtime = read('lib', 'sync', 'runtime.ts');
    const wipe = runtime.slice(runtime.indexOf('export async function wipeOfflineData'));
    const body = wipe.slice(0, wipe.indexOf('\n}\n'));
    for (const step of ['syncEngine.clear()', 'offlineCache.clear()', 'kv.removeItem(OFFLINE_IDENTITY_KEY)', 'shredDataKey()']) expect(body).toContain(step);
  });

  it('every connection to the app database turns secure_delete on (migrations.ts prepareDatabase)', () => {
    expect(read('lib', 'db', 'database.ts')).toMatch(/await prepareDatabase\(db\)/);
    expect(read('lib', 'db', 'migrations.ts')).toMatch(/PRAGMA secure_delete = ON/);
  });

  it('the test cipher is never part of the app', () => {
    const offenders: string[] = [];
    const walk = (dir: string) => {
      for (const entry of readdirSync(dir, { withFileTypes: true })) {
        const path = join(dir, entry.name);
        if (entry.isDirectory()) walk(path);
        else if (/\.(ts|tsx)$/.test(entry.name) && !/\.test\.tsx?$/.test(entry.name) && entry.name !== 'test-cipher.ts' && readFileSync(path, 'utf8').includes('test-cipher')) offenders.push(path);
      }
    };
    walk(SRC);
    expect(offenders).toEqual([]);
  });
});
