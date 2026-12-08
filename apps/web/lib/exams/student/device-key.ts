/**
 * The device key of an exam: a random value this browser tab makes for a sitting and sends with every request of it. The API
 * stores only a digest and binds the attempt to it. It travels in request bodies only.
 *
 * It is held in memory. So that **reloading** the page does not look like a move to another device, it is written to
 * `sessionStorage` (this tab only, gone with the tab) at the moment the page goes away and **taken out again** as soon as the
 * next page reads it. A second tab, a duplicated one included, therefore never finds the key of a running tab: it is another
 * device to the API. The key is deleted when the attempt ends. Nothing else of an exam is ever stored. Pure: the storage and
 * the randomness are injected.
 */

/** The API's shape: 16 to 100 letters, digits, `-` or `_`. */
export const DEVICE_KEY_PATTERN = /^[A-Za-z0-9_-]{16,100}$/;

/** 32 random bytes as 64 hex characters. */
export const DEVICE_KEY_BYTES = 32;

export function deviceKeyFromBytes(bytes: Uint8Array): string {
  if (bytes.length < 16) throw new Error("too few random bytes");
  return Array.from(bytes, (byte) => byte.toString(16).padStart(2, "0")).join("");
}

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

/** Per account and sitting, so that two people using one tab after each other never share a key. */
export function deviceKeyName(userId: string, sittingId: string): string {
  if (!UUID.test(userId) || !UUID.test(sittingId)) throw new Error("not an id");
  return `school.exam.${userId.toLowerCase()}.${sittingId.toLowerCase()}`;
}

export type TabStore = Pick<Storage, "getItem" | "setItem" | "removeItem">;

export function createDeviceKeys(store: () => TabStore | null, randomBytes: (count: number) => Uint8Array) {
  const held = new Map<string, string>();
  const quietly = <T>(action: (storage: TabStore) => T): T | undefined => {
    try {
      const storage = store();
      return storage ? action(storage) : undefined;
    } catch {
      // Storage blocked or full: the key lives in memory only and a reload counts as another device.
      return undefined;
    }
  };
  return {
    /** The key of this account's sitting in this tab: the one held, the one left by a reload, else a new one. */
    forSitting(userId: string, sittingId: string): string {
      const name = deviceKeyName(userId, sittingId);
      const known = held.get(name);
      if (known) return known;
      const left = quietly((storage) => {
        const value = storage.getItem(name);
        storage.removeItem(name);
        return value;
      });
      const key = left && DEVICE_KEY_PATTERN.test(left) ? left : deviceKeyFromBytes(randomBytes(DEVICE_KEY_BYTES));
      held.set(name, key);
      return key;
    },
    /** The page is going away: leave the keys for a reload of this tab. */
    leave(): void {
      for (const [name, key] of held) quietly((storage) => storage.setItem(name, key));
    },
    /** The same page came back (back/forward cache): take them out again. */
    back(): void {
      for (const name of held.keys()) quietly((storage) => storage.removeItem(name));
    },
    /** The attempt ended. Safe when there is none. */
    discard(userId: string, sittingId: string): void {
      const name = deviceKeyName(userId, sittingId);
      held.delete(name);
      quietly((storage) => storage.removeItem(name));
    },
  };
}
