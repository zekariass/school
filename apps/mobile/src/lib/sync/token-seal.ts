import { AESEncryptionKey, AESSealedData, aesDecryptAsync, aesEncryptAsync } from 'expo-crypto';
import * as SecureStore from 'expo-secure-store';

import type { TokenSealer } from './outbox-sql';
import { asciiToBytes, bytesToAscii } from './token-bytes';

/**
 * Seals the token of a queued card scan (M7e) so the SQLite file never holds it in the clear.
 *
 * AES-256-GCM through `expo-crypto`; the key is random per install and lives only in the keychain (iOS) / keystore
 * (Android) through `expo-secure-store`, readable after the first unlock and never synced or backed up
 * (`AFTER_FIRST_UNLOCK_THIS_DEVICE_ONLY`: the outbox is flushed in the background, so "when unlocked" would be too
 * strict). The operation id is the additional authenticated data, so a ciphertext cannot be moved to another row.
 *
 * `shredSealKey()` deletes the key (sign-out, end of session): every sealed token still anywhere on the disk (a free
 * SQLite page, a backup) is unreadable from then on. The keychain survives an iOS uninstall, but the ciphertext does
 * not, so an orphaned key protects nothing.
 */

export const SEAL_KEY_NAME = 'school.checkinSealKey';

const OPTIONS = { keychainAccessible: SecureStore.AFTER_FIRST_UNLOCK_THIS_DEVICE_ONLY } as const;

let keyPromise: Promise<AESEncryptionKey> | null = null;

async function loadKey(): Promise<AESEncryptionKey> {
  const stored = await SecureStore.getItemAsync(SEAL_KEY_NAME, OPTIONS);
  if (stored) return AESEncryptionKey.import(stored, 'base64');
  const created = await AESEncryptionKey.generate();
  await SecureStore.setItemAsync(SEAL_KEY_NAME, await created.encoded('base64'), OPTIONS);
  return created;
}

function sealKey(): Promise<AESEncryptionKey> {
  keyPromise ??= loadKey().catch((error: unknown) => {
    keyPromise = null;
    throw error;
  });
  return keyPromise;
}

export const tokenSealer: TokenSealer = {
  async seal(token, opId) {
    const sealed = await aesEncryptAsync(asciiToBytes(token), await sealKey(), { additionalData: asciiToBytes(opId) });
    return sealed.combined('base64');
  },
  async open(sealed, opId) {
    try {
      const data = AESSealedData.fromCombined(sealed);
      const bytes = await aesDecryptAsync(data, await sealKey(), { output: 'bytes', additionalData: asciiToBytes(opId) });
      return bytesToAscii(bytes);
    } catch {
      return null;
    }
  },
};

/** Deletes the key: sealed tokens become unreadable. Safe to call when there is none. */
export async function shredSealKey(): Promise<void> {
  keyPromise = null;
  try {
    await SecureStore.deleteItemAsync(SEAL_KEY_NAME, OPTIONS);
  } catch {
    // The keystore is unavailable: nothing can be read from it either.
  }
}
