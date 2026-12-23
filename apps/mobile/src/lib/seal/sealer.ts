import { bytesToUtf8, utf8ToBytes } from './utf8';

/**
 * Sealing of what the phone keeps on its disk (U-55): the offline read cache, the outbox, the remembered profile and the
 * persisted query cache. Every value is AES-256-GCM ciphertext under one random key per install that lives only in the
 * keychain (iOS) / keystore (Android); see `device.ts`. This file is pure so the rules are tested with real AES in vitest.
 *
 * - A sealed value is `s1:` followed by the base64 of nonce (12 bytes), ciphertext and tag (16 bytes). Anything without the
 *   prefix was written by a build before U-55 (clear text): callers decide whether to convert it or drop it.
 * - The **context** is the additional authenticated data. It names the table, the column and the row (for example
 *   `cache|<owner>|roster|<class>|`), so a ciphertext copied into another row, column or owner does not open.
 * - `open` answers `null` when the value does not open (another key, another row, damaged, not UTF-8): the caller drops the row
 *   as lost and never guesses. It throws only when the key itself cannot be read (the keystore is unavailable): then nothing
 *   is dropped, the read fails and is tried again later.
 */

export const SEALED_PREFIX = 's1:';

/** Seals and opens text, bound to a context. */
export interface DataSealer {
  seal(plaintext: string, context: string): Promise<string>;
  /** Null when it does not open; throws only when the key is unavailable. */
  open(sealed: string, context: string): Promise<string | null>;
}

/** AES-GCM over bytes with additional data; base64 of nonce, ciphertext and tag. */
export interface AeadCipher {
  encrypt(plaintext: Uint8Array, additionalData: Uint8Array): Promise<string>;
  /** Null when authentication fails or the input is malformed; throws when the key is unavailable. */
  decrypt(combinedBase64: string, additionalData: Uint8Array): Promise<Uint8Array | null>;
}

/** True when the value was written sealed (by U-55 or later). */
export const isSealed = (value: string | null | undefined): value is string => typeof value === 'string' && value.startsWith(SEALED_PREFIX);

export function createSealer(cipher: AeadCipher): DataSealer {
  return {
    async seal(plaintext, context) {
      return SEALED_PREFIX + (await cipher.encrypt(utf8ToBytes(plaintext), utf8ToBytes(context)));
    },
    async open(sealed, context) {
      // A card token sealed before U-55 has no prefix (same key, the operation id as context): it still opens.
      const body = sealed.startsWith(SEALED_PREFIX) ? sealed.slice(SEALED_PREFIX.length) : sealed;
      if (body.length === 0) return null;
      const bytes = await cipher.decrypt(body, utf8ToBytes(context));
      if (bytes === null) return null;
      try {
        return bytesToUtf8(bytes);
      } catch {
        return null;
      }
    },
  };
}

/**
 * The contexts in one place, so two kinds of value can never share one. A card token keeps the bare operation id it used
 * before U-55 (a UUID never contains `|`, so it cannot collide with the others).
 */
export const sealContext = {
  outboxToken: (opId: string) => opId,
  outboxPayload: (opId: string) => `outbox|payload|${opId}`,
  outboxConflict: (opId: string) => `outbox|conflict|${opId}`,
  outboxDetail: (opId: string) => `outbox|detail|${opId}`,
  cache: (ownerId: string, kind: string, scope: string, entryKey: string) => `cache|${ownerId}|${kind}|${scope}|${entryKey}`,
  keyValue: (key: string) => `kv|${key}`,
} as const;
