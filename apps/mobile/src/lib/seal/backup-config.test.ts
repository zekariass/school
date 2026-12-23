/// <reference types="node" />
import { readFileSync } from 'node:fs';
import { createRequire } from 'node:module';
import { join } from 'node:path';

import { describe, expect, it } from 'vitest';

/**
 * U-55: no backup or device transfer carries the app's data. Reads `app.json` and runs the pure parts of
 * `plugins/with-data-protection.js` (the result was also checked in a real `npx expo prebuild --no-install`; see the README).
 */
const ROOT = join(__dirname, '..', '..', '..');
const require = createRequire(import.meta.url);
const plugin = require(join(ROOT, 'plugins', 'with-data-protection.js')) as {
  applyBackupRules: (manifest: Manifest) => Manifest;
  addBackupExclusion: (source: string) => string;
  DATA_EXTRACTION_RULES_XML: string;
  FULL_BACKUP_CONTENT_XML: string;
  DOMAINS: string[];
};

interface Manifest {
  manifest: { $?: Record<string, string>; application?: { $?: Record<string, string> }[] };
}

type Plugin = string | [string, Record<string, unknown>];
const app = (JSON.parse(readFileSync(join(ROOT, 'app.json'), 'utf8')) as { expo: { plugins: Plugin[]; android: Record<string, unknown> } }).expo;
const names = app.plugins.map((entry) => (Array.isArray(entry) ? entry[0] : entry));
const options = (name: string): Record<string, unknown> => {
  const entry = app.plugins.find((candidate) => (Array.isArray(candidate) ? candidate[0] : candidate) === name);
  return Array.isArray(entry) ? entry[1] : {};
};

/** The template's AppDelegate (expo/template.tgz of SDK 58), shortened. */
const APP_DELEGATE = `internal import Expo
import React

@main
class AppDelegate: ExpoAppDelegate {
  public override func application(
    _ application: UIApplication,
    didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]? = nil
  ) -> Bool {
    let delegate = ReactNativeDelegate()
    return super.application(application, didFinishLaunchingWithOptions: launchOptions)
  }
}
`;

describe('backups of the phone (U-55)', () => {
  it('turns Android backup off and lets no plugin write rules that back up the shared preferences', () => {
    expect(app.android.allowBackup).toBe(false);
    expect(options('expo-secure-store').configureAndroidBackup).toBe(false);
    expect(names).toContain('./plugins/with-data-protection');
  });

  it('names its own rules on the application, overriding a library\'s allowBackup, and keeps other replaced attributes', () => {
    const manifest = plugin.applyBackupRules({
      manifest: { $: { 'xmlns:android': 'http://schemas.android.com/apk/res/android' }, application: [{ $: { 'android:allowBackup': 'true', 'android:fullBackupContent': '@xml/secure_store_backup_rules', 'tools:replace': 'android:label' } }] },
    });
    expect(manifest.manifest.$?.['xmlns:tools']).toBe('http://schemas.android.com/tools');
    expect(manifest.manifest.application?.[0]?.$).toMatchObject({
      'android:allowBackup': 'false',
      'android:fullBackupContent': '@xml/school_backup_rules',
      'android:dataExtractionRules': '@xml/school_data_extraction_rules',
      'tools:replace': 'android:label,android:allowBackup,android:fullBackupContent,android:dataExtractionRules',
    });
    expect(() => plugin.applyBackupRules({ manifest: {} })).toThrow();
  });

  it('excludes every domain from the cloud backup and from the device-to-device transfer of Android 12+', () => {
    expect(plugin.DOMAINS).toEqual(['root', 'file', 'database', 'sharedpref', 'external', 'device_root', 'device_file', 'device_database', 'device_sharedpref']);
    const xml = plugin.DATA_EXTRACTION_RULES_XML;
    for (const section of ['cloud-backup', 'device-transfer']) {
      const body = xml.slice(xml.indexOf(`<${section}>`), xml.indexOf(`</${section}>`));
      for (const domain of plugin.DOMAINS) expect(body, `${section} ${domain}`).toContain(`<exclude domain="${domain}" path="." />`);
      expect(body).not.toContain('<include');
    }
    for (const domain of plugin.DOMAINS) expect(plugin.FULL_BACKUP_CONTENT_XML).toContain(`<exclude domain="${domain}" path="." />`);
    expect(plugin.FULL_BACKUP_CONTENT_XML).not.toContain('<include');
  });

  it('marks the Documents and SQLite folders as excluded from iOS backups at launch, before React Native starts, once', () => {
    const patched = plugin.addBackupExclusion(APP_DELEGATE);
    expect(patched.indexOf('SchoolBackupExclusion.apply()')).toBeLessThan(patched.indexOf('return super.application('));
    expect(patched).toMatch(/values\.isExcludedFromBackup = true/);
    expect(patched).toMatch(/for: \.documentDirectory, in: \.userDomainMask/);
    expect(patched).toMatch(/appendingPathComponent\("SQLite", isDirectory: true\)/);
    expect(plugin.addBackupExclusion(patched)).toBe(patched);
    expect(() => plugin.addBackupExclusion('class AppDelegate {}')).toThrow();
  });

  it('expo-sqlite keeps its databases in that SQLite folder of the documents (iOS) and of the files (Android)', () => {
    const entry = require.resolve('expo-sqlite');
    const pkg = entry.slice(0, entry.lastIndexOf('/expo-sqlite/') + '/expo-sqlite/'.length);
    const ios = readFileSync(join(pkg, 'ios', 'SQLiteModule.swift'), 'utf8');
    expect(ios).toMatch(/documentDirectory\?\.appendingPathComponent\("SQLite"\)/);
    const android = readFileSync(join(pkg, 'android', 'src', 'main', 'java', 'expo', 'modules', 'sqlite', 'SQLiteModule.kt'), 'utf8');
    expect(android).toMatch(/filesDir\.canonicalPath \+ File\.separator \+ "SQLite"/);
  });
});
