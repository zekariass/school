import { getRandomBytes } from 'expo-crypto';
import * as SecureStore from 'expo-secure-store';

import { createDeviceKeys, type DeviceKeys, type KeyStore } from './device-key';

/** The keychain (iOS) / keystore (Android): readable when the phone is unlocked, never synced or backed up. */
const OPTIONS = { keychainAccessible: SecureStore.WHEN_UNLOCKED_THIS_DEVICE_ONLY } as const;

const store: KeyStore = {
  get: (name) => SecureStore.getItemAsync(name, OPTIONS),
  set: (name, value) => SecureStore.setItemAsync(name, value, OPTIONS),
  delete: (name) => SecureStore.deleteItemAsync(name, OPTIONS),
};

/** The device keys of this phone's exams (secure storage only). */
export const deviceKeys: DeviceKeys = createDeviceKeys(store, getRandomBytes);
