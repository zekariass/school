import { readFileSync } from 'node:fs';
import { join } from 'node:path';

import { describe, expect, it } from 'vitest';

const ROOT = join(__dirname, '..', '..', '..');
const read = (file: string): unknown => JSON.parse(readFileSync(join(ROOT, file), 'utf8'));

type Plugin = string | [string, Record<string, unknown>];
const app = read('app.json') as { expo: { plugins: Plugin[]; ios?: { infoPlist?: Record<string, unknown> }; locales: Record<string, string> } };
const pkg = read('package.json') as { dependencies: Record<string, string> };
const am = read('locales/am.json') as { ios: Record<string, string> };

const options = (name: string): Record<string, unknown> => {
  const entry = app.expo.plugins.find((plugin) => (Array.isArray(plugin) ? plugin[0] : plugin) === name);
  return Array.isArray(entry) ? entry[1] : {};
};

/**
 * The QR check-in uses the camera and nothing else: no media library (beyond what the avatar and post pickers already needed),
 * no location (D38). The only microphone is the online lesson's (M46): its text says so, it is the same on every plugin that writes
 * it, and the QR scanner itself never records audio (`recordAudioAndroid` stays off for `expo-camera`). The permission text is in
 * English (the plugin) and Amharic (`locales/am.json`).
 */
const LESSON_MICROPHONE = 'Allow School to use the microphone only while you are in an online lesson.';

describe('permissions of the QR check-in', () => {
  it('asks for the camera, with a text that says what it is for, in English and Amharic', () => {
    const camera = options('expo-camera');
    expect(camera.recordAudioAndroid).toBe(false);
    expect(String(camera.cameraPermission)).toMatch(/QR/);
    expect(app.expo.locales.am).toBe('./locales/am.json');
    expect(am.ios.NSCameraUsageDescription).toMatch(/QR/);
  });

  it('says the same thing on both plugins that write the camera text (the last one would otherwise win silently)', () => {
    expect(options('expo-image-picker').cameraPermission).toBe(options('expo-camera').cameraPermission);
    expect(options('@cloudflare/react-native-webrtc').cameraPermission).toBe(options('expo-camera').cameraPermission);
    expect(options('@cloudflare/realtimekit-react-native').cameraPermission).toBe(options('expo-camera').cameraPermission);
  });

  it('says the same about the microphone on every plugin that writes it (the lesson room only), in English and Amharic', () => {
    for (const plugin of ['expo-image-picker', 'expo-audio', 'expo-camera', '@cloudflare/react-native-webrtc', '@cloudflare/realtimekit-react-native']) {
      expect(options(plugin).microphonePermission, plugin).toBe(LESSON_MICROPHONE);
    }
    expect(options('expo-audio').recordAudioAndroid).toBe(false);
    expect(am.ios.NSMicrophoneUsageDescription).toBeTruthy();
  });

  it('blocks the location permissions the lesson kit declares (D38), in the Android config', () => {
    const blocked = (app.expo as unknown as { android: { blockedPermissions: string[] } }).android.blockedPermissions;
    expect(blocked).toEqual(expect.arrayContaining(['android.permission.ACCESS_FINE_LOCATION', 'android.permission.ACCESS_COARSE_LOCATION']));
  });

  it('has no location or extra media-library permission, in the config or in the Amharic strings', () => {
    const names = app.expo.plugins.map((plugin) => (Array.isArray(plugin) ? plugin[0] : plugin));
    expect(names).not.toContain('expo-location');
    expect(names).not.toContain('expo-media-library');
    expect(pkg.dependencies).not.toHaveProperty('expo-location');
    expect(pkg.dependencies).not.toHaveProperty('expo-media-library');
    expect(JSON.stringify(app.expo.ios?.infoPlist ?? {})).not.toMatch(/Location|Microphone/i);
    expect(Object.keys(am.ios).filter((key) => /Location/i.test(key))).toEqual([]);
  });
});
