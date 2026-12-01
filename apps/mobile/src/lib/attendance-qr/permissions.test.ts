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
 * The QR check-in uses the camera and nothing else: no microphone, no media library (beyond what the avatar and post pickers
 * already needed), no location (D38). The permission text is in English (the plugin) and Amharic (`locales/am.json`).
 */
describe('permissions of the QR check-in', () => {
  it('asks for the camera only, with a text that says what it is for, in English and Amharic', () => {
    const camera = options('expo-camera');
    expect(camera.microphonePermission).toBe(false);
    expect(camera.recordAudioAndroid).toBe(false);
    expect(String(camera.cameraPermission)).toMatch(/QR/);
    expect(app.expo.locales.am).toBe('./locales/am.json');
    expect(am.ios.NSCameraUsageDescription).toMatch(/QR/);
  });

  it('says the same thing on both plugins that write the camera text (the last one would otherwise win silently)', () => {
    expect(options('expo-image-picker').cameraPermission).toBe(options('expo-camera').cameraPermission);
    expect(options('expo-image-picker').microphonePermission).toBe(false);
  });

  it('has no microphone, location or extra media-library permission, in the config or in the Amharic strings', () => {
    const names = app.expo.plugins.map((plugin) => (Array.isArray(plugin) ? plugin[0] : plugin));
    expect(names).not.toContain('expo-location');
    expect(names).not.toContain('expo-media-library');
    expect(pkg.dependencies).not.toHaveProperty('expo-location');
    expect(pkg.dependencies).not.toHaveProperty('expo-media-library');
    expect(JSON.stringify(app.expo.ios?.infoPlist ?? {})).not.toMatch(/Location|Microphone/i);
    expect(Object.keys(am.ios).filter((key) => /Location|Microphone/i.test(key))).toEqual([]);
  });
});
