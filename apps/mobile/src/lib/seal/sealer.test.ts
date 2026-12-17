/// <reference types="node" />
import { readFileSync } from 'node:fs';
import { join } from 'node:path';

import { describe, expect, it } from 'vitest';

import { SEALED_PREFIX, createSealer, isSealed, sealContext } from './sealer';
import { testCipher } from './test-cipher';
import { bytesToUtf8, utf8ToBytes } from './utf8';

const OP = '00000000-0000-4000-8000-000000000001';

describe('UTF-8 without TextDecoder', () => {
  it('round-trips Latin, Ge\'ez, emoji and the empty string, byte for byte like Node', () => {
    for (const text of ['', 'Abel Kebede', 'አበበ ቢቂላ', 'ʻŌlelo 👩🏽‍🏫 ✓', '\u0000\u007f\u0080߿ࠀ￿']) {
      const bytes = utf8ToBytes(text);
      expect(Buffer.from(bytes).equals(Buffer.from(text, 'utf8'))).toBe(true);
      expect(bytesToUtf8(bytes)).toBe(text);
    }
  });

  it('refuses malformed input rather than guessing', () => {
    for (const bad of [[0xff], [0xc0, 0x80], [0xe0, 0x80, 0x80], [0xed, 0xa0, 0x80], [0xf4, 0x90, 0x80, 0x80], [0xc3], [0xe1, 0x88]]) {
      expect(() => bytesToUtf8(Uint8Array.from(bad)), JSON.stringify(bad)).toThrow();
    }
    expect(() => utf8ToBytes('\ud800')).toThrow();
    expect(() => utf8ToBytes('\udc00x')).toThrow();
  });
});

describe('the data sealer', () => {
  it('seals to the s1: mark and base64 of nonce, ciphertext and tag, and opens with the same context', async () => {
    const { sealer } = testCipher();
    const sealed = await sealer.seal('አበበ — ABSENT', 'cache|t|roster|c|');
    expect(sealed).toMatch(/^s1:[A-Za-z0-9+/]+=*$/);
    expect(isSealed(sealed)).toBe(true);
    // 12-byte nonce + plaintext + 16-byte tag.
    expect(Buffer.from(sealed.slice(SEALED_PREFIX.length), 'base64').length).toBe(12 + utf8ToBytes('አበበ — ABSENT').length + 16);
    expect(await sealer.open(sealed, 'cache|t|roster|c|')).toBe('አበበ — ABSENT');
  });

  it('never seals the same text to the same value (a fresh nonce each time)', async () => {
    const { sealer } = testCipher();
    expect(await sealer.seal('same', 'x')).not.toBe(await sealer.seal('same', 'x'));
  });

  it('answers null (lost) for another context, another key, a flipped bit or a truncated value', async () => {
    const keys = testCipher();
    const sealed = await keys.sealer.seal('marks', sealContext.outboxPayload(OP));
    expect(await keys.sealer.open(sealed, sealContext.outboxConflict(OP))).toBeNull();
    expect(await keys.sealer.open(sealed, sealContext.outboxPayload('00000000-0000-4000-8000-000000000002'))).toBeNull();
    const bytes = Buffer.from(sealed.slice(3), 'base64');
    bytes[14] = bytes[14]! ^ 1;
    expect(await keys.sealer.open(`s1:${bytes.toString('base64')}`, sealContext.outboxPayload(OP))).toBeNull();
    expect(await keys.sealer.open(sealed.slice(0, 20), sealContext.outboxPayload(OP))).toBeNull();
    expect(await keys.sealer.open('s1:', sealContext.outboxPayload(OP))).toBeNull();
    keys.lose();
    expect(await keys.sealer.open(sealed, sealContext.outboxPayload(OP))).toBeNull();
  });

  it('throws (does not answer lost) when the keystore cannot be read, for sealing and opening', async () => {
    const keys = testCipher();
    const sealed = await keys.sealer.seal('x', 'c');
    keys.fail();
    await expect(keys.sealer.seal('x', 'c')).rejects.toThrow();
    await expect(keys.sealer.open(sealed, 'c')).rejects.toThrow();
  });

  it('opens a card token sealed by M7e (no mark, the bare operation id as context)', async () => {
    const keys = testCipher();
    // What M7e's token-seal.ts wrote: `combined('base64')` of AES-GCM with the operation id as additional data.
    const legacy = await keys.cipher.encrypt(utf8ToBytes('Zm9vYmFyYmF6cXV4000001'), utf8ToBytes(OP));
    expect(isSealed(legacy)).toBe(false);
    expect(await keys.sealer.open(legacy, sealContext.outboxToken(OP))).toBe('Zm9vYmFyYmF6cXV4000001');
  });

  it('answers null for plaintext that is not UTF-8', async () => {
    const keys = testCipher();
    const raw = await keys.cipher.encrypt(Uint8Array.from([0xff, 0xfe]), utf8ToBytes('c'));
    expect(await createSealer(keys.cipher).open(`s1:${raw}`, 'c')).toBeNull();
  });

  it('gives every kind of value its own context, so none can be opened as another', () => {
    const contexts = [
      sealContext.outboxToken(OP),
      sealContext.outboxPayload(OP),
      sealContext.outboxConflict(OP),
      sealContext.outboxDetail(OP),
      sealContext.cache('t', 'roster', OP, ''),
      sealContext.keyValue('school.offlineIdentity'),
    ];
    expect(new Set(contexts).size).toBe(contexts.length);
    // The token's context (a UUID) can never contain the separator of the others.
    expect(sealContext.outboxToken(OP)).not.toContain('|');
  });

  it('keeps the key name M7e shipped with, in the keychain only, readable after the first unlock and never migrated', () => {
    const device = readFileSync(join(__dirname, 'device.ts'), 'utf8');
    expect(device).toMatch(/DATA_KEY_NAME = 'school\.checkinSealKey'/);
    expect(device).toMatch(/keychainAccessible: SecureStore\.AFTER_FIRST_UNLOCK_THIS_DEVICE_ONLY/);
    expect(device).not.toMatch(/AsyncStorage|kv-store|expo-sqlite|console\./);
  });
});
