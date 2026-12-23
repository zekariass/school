import { AESEncryptionKey, AESSealedData, aesDecryptAsync, aesEncryptAsync } from 'expo-crypto';
import * as SecureStore from 'expo-secure-store';

import { createSealer, type AeadCipher, type DataSealer } from './sealer';

/**
 * The device's sealing key (U-55; first used in M7e for the card tokens of queued scans).
 *
 * AES-256-GCM through `expo-crypto`; the key is random per install and lives only in the keychain (iOS) / keystore (Android)
 * through `expo-secure-store`, readable after the first unlock and never synced, backed up or moved to another phone
 * (`AFTER_FIRST_UNLOCK_THIS_DEVICE_ONLY`: the outbox is flushed when the app returns to the foreground, so "when unlocked" is
 * not needed). The key name is the one M7e shipped with, so tokens sealed before U-55 still open.
 *
 * `shredDataKey()` deletes it (sign-out, end of session): everything sealed that is still anywhere on the disk (a free SQLite
 * page, an old WAL frame) is unreadable from then on, and the next write makes a new key. The keychain survives an iOS
 * uninstall, but the ciphertext does not, so an orphaned key protects nothing and reveals nothing.
 */

export const DATA_KEY_NAME = 'school.checkinSealKey';

const OPTIONS = { keychainAccessible: SecureStore.AFTER_FIRST_UNLOCK_THIS_DEVICE_ONLY } as const;

let keyPromise: Promise<AESEncryptionKey> | null = null;
/** Bumped by every shred, so a key being created while the old one is shredded is never stored. */
let generation = 0;

async function loadKey(started: number): Promise<AESEncryptionKey> {
  // A failing keystore throws here, before anything is created: an unreadable key is never replaced by a new one.
  const stored = await SecureStore.getItemAsync(DATA_KEY_NAME, OPTIONS);
  if (stored) return AESEncryptionKey.import(stored, 'base64');
  const created = await AESEncryptionKey.generate();
  if (started !== generation) throw new Error('data key shredded meanwhile');
  await SecureStore.setItemAsync(DATA_KEY_NAME, await created.encoded('base64'), OPTIONS);
  return created;
}

function dataKey(): Promise<AESEncryptionKey> {
  if (keyPromise) return keyPromise;
  const loading: Promise<AESEncryptionKey> = loadKey(generation).catch((error: unknown) => {
    if (keyPromise === loading) keyPromise = null;
    throw error;
  });
  keyPromise = loading;
  return loading;
}

const deviceCipher: AeadCipher = {
  async encrypt(plaintext, additionalData) {
    const sealed = await aesEncryptAsync(plaintext, await dataKey(), { additionalData });
    return sealed.combined('base64');
  },
  async decrypt(combinedBase64, additionalData) {
    const key = await dataKey();
    try {
      const data = AESSealedData.fromCombined(combinedBase64);
      return await aesDecryptAsync(data, key, { output: 'bytes', additionalData });
    } catch {
      return null;
    }
  },
};

/** Seals and opens everything the app keeps on its disk. */
export const dataSealer: DataSealer = createSealer(deviceCipher);

/** Deletes the key: everything sealed becomes unreadable. Safe to call when there is none. */
export async function shredDataKey(): Promise<void> {
  generation++;
  keyPromise = null;
  try {
    await SecureStore.deleteItemAsync(DATA_KEY_NAME, OPTIONS);
  } catch {
    // The keystore is unavailable: nothing can be read from it either.
  }
}
