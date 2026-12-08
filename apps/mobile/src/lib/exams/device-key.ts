/**
 * The device key of an exam (`ExamPaperModels`): a random value the phone generates once for a sitting and sends with every
 * request of it. The API stores only a digest and binds the attempt to it. It is kept in the keychain / keystore (secure
 * storage), named by the sitting, and deleted when the attempt ends. Pure here: the storage and the randomness are injected.
 */

/** The API's shape: 16 to 100 letters, digits, `-` or `_`. */
export const DEVICE_KEY_PATTERN = /^[A-Za-z0-9_-]{16,100}$/;

export const isDeviceKey = (value: unknown): value is string => typeof value === 'string' && DEVICE_KEY_PATTERN.test(value);

/** 32 random bytes as 64 hex characters. */
export const DEVICE_KEY_BYTES = 32;

export function deviceKeyFromBytes(bytes: Uint8Array): string {
  if (bytes.length < 16) throw new Error('too few random bytes');
  return Array.from(bytes, (byte) => byte.toString(16).padStart(2, '0')).join('');
}

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

/** The secure-storage name: only letters, digits, `.`, `-` and `_` are allowed there, and a sitting id is a UUID. */
export function deviceKeyName(sittingId: string): string {
  if (!UUID.test(sittingId)) throw new Error('not a sitting id');
  return `school.exam.${sittingId.toLowerCase()}`;
}

export interface KeyStore {
  get(name: string): Promise<string | null>;
  set(name: string, value: string): Promise<void>;
  delete(name: string): Promise<void>;
}

export interface DeviceKeys {
  /** The key of this sitting on this device: the stored one, else a new random one that is stored first. */
  forSitting(sittingId: string): Promise<string>;
  /** Deletes the key (the attempt ended). Safe when there is none. */
  discard(sittingId: string): Promise<void>;
}

export function createDeviceKeys(store: KeyStore, randomBytes: (count: number) => Uint8Array): DeviceKeys {
  const pending = new Map<string, Promise<string>>();
  return {
    forSitting(sittingId) {
      const name = deviceKeyName(sittingId);
      const running = pending.get(name);
      if (running) return running;
      const created = (async () => {
        const stored = await store.get(name);
        if (isDeviceKey(stored)) return stored;
        const key = deviceKeyFromBytes(randomBytes(DEVICE_KEY_BYTES));
        await store.set(name, key);
        return key;
      })().finally(() => pending.delete(name));
      pending.set(name, created);
      return created;
    },
    async discard(sittingId) {
      const name = deviceKeyName(sittingId);
      await pending.get(name)?.catch(() => undefined);
      await store.delete(name);
    },
  };
}
