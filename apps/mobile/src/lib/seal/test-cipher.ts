/// <reference types="node" />
import { createCipheriv, createDecipheriv, randomBytes } from 'node:crypto';

import { createSealer, type AeadCipher, type DataSealer } from './sealer';

/**
 * Tests only (imported by `*.test.ts`, never by the app): the same AES-256-GCM layout as `expo-crypto` (12-byte nonce,
 * ciphertext, 16-byte tag, base64), on Node's crypto, so the storage tests run real encryption. `lose()` swaps the key the
 * way a shredded or reset keystore does; `fail()` makes the keystore unavailable.
 */
export function testCipher() {
  const state = { key: randomBytes(32), unavailable: false };
  const cipher: AeadCipher = {
    async encrypt(plaintext, additionalData) {
      if (state.unavailable) throw new Error('keystore unavailable');
      const nonce = randomBytes(12);
      const aes = createCipheriv('aes-256-gcm', state.key, nonce);
      aes.setAAD(additionalData);
      const body = Buffer.concat([aes.update(plaintext), aes.final()]);
      return Buffer.concat([nonce, body, aes.getAuthTag()]).toString('base64');
    },
    async decrypt(combinedBase64, additionalData) {
      if (state.unavailable) throw new Error('keystore unavailable');
      const bytes = Buffer.from(combinedBase64, 'base64');
      if (bytes.length < 28) return null;
      try {
        const aes = createDecipheriv('aes-256-gcm', state.key, bytes.subarray(0, 12));
        aes.setAAD(additionalData);
        aes.setAuthTag(bytes.subarray(bytes.length - 16));
        return new Uint8Array(Buffer.concat([aes.update(bytes.subarray(12, bytes.length - 16)), aes.final()]));
      } catch {
        return null;
      }
    },
  };
  const sealer: DataSealer = createSealer(cipher);
  return {
    cipher,
    sealer,
    /** The key is gone (shredded at sign-out, a reset keystore): a new one is used from now on. */
    lose() {
      state.key = randomBytes(32);
    },
    /** The keystore cannot be read at all (or again, with `false`). */
    fail(unavailable = true) {
      state.unavailable = unavailable;
    },
  };
}
