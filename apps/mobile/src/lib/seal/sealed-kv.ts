import { isSealed, sealContext, type DataSealer } from './sealer';

/** The part of the AsyncStorage-like kv store (`expo-sqlite/kv-store`) the sealed wrapper needs. */
export interface KeyValueStore {
  getItem(key: string): Promise<string | null>;
  setItem(key: string, value: string): Promise<void>;
  removeItem(key: string): Promise<void>;
}

export interface SealedKeyValueOptions {
  /**
   * What to do with a value written in the clear by a build before U-55: `convert` returns it and writes it back sealed (the
   * remembered profile, so a teacher who updates the app offline still opens it), `drop` removes it and answers null (a cache
   * that is simply fetched again).
   */
  readonly clearValues: 'convert' | 'drop';
}

/**
 * A kv store whose values are sealed (`sealer.ts`), each bound to its key. A value that does not open (the key was shredded at
 * sign-out, a damaged value) is removed and read as absent; when the keystore itself is unavailable the read throws and nothing
 * is removed. Keys are not secret and stay clear.
 */
export function sealedKeyValue(store: KeyValueStore, sealer: DataSealer, options: SealedKeyValueOptions): KeyValueStore {
  return {
    async getItem(key) {
      const value = await store.getItem(key);
      if (value === null) return null;
      if (!isSealed(value)) {
        if (options.clearValues === 'drop') {
          await store.removeItem(key);
          return null;
        }
        await store.setItem(key, await sealer.seal(value, sealContext.keyValue(key)));
        return value;
      }
      const opened = await sealer.open(value, sealContext.keyValue(key));
      if (opened === null) await store.removeItem(key);
      return opened;
    },
    async setItem(key, value) {
      await store.setItem(key, await sealer.seal(value, sealContext.keyValue(key)));
    },
    removeItem: (key) => store.removeItem(key),
  };
}
