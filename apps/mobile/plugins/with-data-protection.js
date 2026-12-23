/**
 * Config plugin of the phone's data at rest (U-55): nothing the app stores goes into a backup or a transfer to a new phone.
 *
 * The SQLite files (`school.db`: the outbox and the offline cache of a teacher's classes; `ExpoSQLiteStorage`: preferences,
 * the remembered profile and the persisted query cache) hold sealed values (`src/lib/seal`) whose key lives in the
 * keychain/keystore and never leaves the phone. A copy of the files in a backup would therefore be unreadable on its own;
 * excluding them is the second line, so that not even the ciphertext and the clear ids leave the phone.
 *
 * Android: `allowBackup` is false in `app.json` (no cloud backup, no `adb backup`), and because Android 12+ still moves app data
 * in a device-to-device transfer when only `allowBackup` is off, `android:dataExtractionRules` excludes every domain from both
 * the cloud backup and the device transfer (and `android:fullBackupContent` does the same for Android 11 and older). The
 * `expo-secure-store` plugin is told not to write its own rules (`configureAndroidBackup: false`): they would back up the
 * shared preferences.
 *
 * iOS: `AppDelegate.swift` marks the app's Documents folder and its `SQLite` folder (where expo-sqlite keeps every database)
 * as excluded from iCloud and computer backups at every launch, before any database is opened (`isExcludedFromBackup` on a
 * folder covers what it contains). The keychain item of the key is `AFTER_FIRST_UNLOCK_THIS_DEVICE_ONLY`: never backed up or
 * migrated either.
 *
 * Check the result with `npx expo prebuild --no-install` (the native folders are git-ignored): the manifest, the two XML files in
 * `android/app/src/main/res/xml` and `ios/<name>/AppDelegate.swift`. The pure functions below are tested
 * (`src/lib/seal/backup-config.test.ts`).
 */
const fs = require('node:fs');
const path = require('node:path');
const { AndroidConfig, createRunOncePlugin, withAndroidManifest, withAppDelegate, withDangerousMod } = require('@expo/config-plugins');

const BACKUP_RULES = 'school_backup_rules';
const EXTRACTION_RULES = 'school_data_extraction_rules';

/** Every storage domain Android knows, credential-protected and device-protected. */
const DOMAINS = ['root', 'file', 'database', 'sharedpref', 'external', 'device_root', 'device_file', 'device_database', 'device_sharedpref'];
const excludes = (indent) => DOMAINS.map((domain) => `${indent}<exclude domain="${domain}" path="." />`).join('\n');

/** Android 12 and later: nothing goes into a cloud backup or a device-to-device transfer. */
const DATA_EXTRACTION_RULES_XML = `<?xml version="1.0" encoding="utf-8"?>
<!-- U-55 (plugins/with-data-protection.js): the app's data never leaves the phone in a backup or a transfer. -->
<data-extraction-rules>
  <cloud-backup>
${excludes('    ')}
  </cloud-backup>
  <device-transfer>
${excludes('    ')}
  </device-transfer>
</data-extraction-rules>
`;

/** Android 11 and older (ignored while allowBackup is false, kept so that turning it on later still backs up nothing). */
const FULL_BACKUP_CONTENT_XML = `<?xml version="1.0" encoding="utf-8"?>
<!-- U-55 (plugins/with-data-protection.js): the app's data never leaves the phone in a backup. -->
<full-backup-content>
${excludes('  ')}
</full-backup-content>
`;

/**
 * @param {{ manifest: { $?: Record<string, string>, application?: Array<{ $?: Record<string, string> }> } }} manifest
 * @returns the manifest with backups off and the rules above named on the application (overriding any library's value)
 */
function applyBackupRules(manifest) {
  const root = manifest.manifest;
  root.$ = { ...(root.$ ?? {}), 'xmlns:tools': 'http://schemas.android.com/tools' };
  const application = root.application?.[0];
  if (!application) throw new Error('with-data-protection: the manifest has no <application>');
  const attributes = application.$ ?? {};
  const replaced = new Set((attributes['tools:replace'] ?? '').split(',').map((name) => name.trim()).filter(Boolean));
  for (const name of ['android:allowBackup', 'android:fullBackupContent', 'android:dataExtractionRules']) replaced.add(name);
  application.$ = {
    ...attributes,
    'android:allowBackup': 'false',
    'android:fullBackupContent': `@xml/${BACKUP_RULES}`,
    'android:dataExtractionRules': `@xml/${EXTRACTION_RULES}`,
    'tools:replace': [...replaced].join(','),
  };
  return manifest;
}

const IOS_MARKER = '// U-55 (with-data-protection): exclude the app data from backups';
const IOS_CALL = `    ${IOS_MARKER}\n    SchoolBackupExclusion.apply()\n`;
const IOS_HELPER = `
${IOS_MARKER}: the Documents folder and expo-sqlite's \`SQLite\` folder in it, created when missing so the
// flag is in place before the first database is opened. Run at every launch (setting it again is harmless).
enum SchoolBackupExclusion {
  static func apply() {
    let fileManager = FileManager.default
    guard let documents = fileManager.urls(for: .documentDirectory, in: .userDomainMask).first else { return }
    for folder in [documents, documents.appendingPathComponent("SQLite", isDirectory: true)] {
      var url = folder
      try? fileManager.createDirectory(at: url, withIntermediateDirectories: true)
      var values = URLResourceValues()
      values.isExcludedFromBackup = true
      try? url.setResourceValues(values)
    }
  }
}
`;
const IOS_ANCHOR = 'return super.application(application, didFinishLaunchingWithOptions: launchOptions)';

/**
 * @param {string} source the generated AppDelegate.swift
 * @returns the source with the exclusion called first thing at launch and its helper appended (once)
 */
function addBackupExclusion(source) {
  if (source.includes(IOS_MARKER)) return source;
  const at = source.indexOf(IOS_ANCHOR);
  // Fail the build rather than ship without the exclusion when the template changes.
  if (at < 0) throw new Error('with-data-protection: AppDelegate.swift has no didFinishLaunching return to hook into');
  const lineStart = source.lastIndexOf('\n', at) + 1;
  return `${source.slice(0, lineStart)}${IOS_CALL}${source.slice(lineStart)}${source.endsWith('\n') ? '' : '\n'}${IOS_HELPER}`;
}

const withDataProtection = (config) => {
  config = withAndroidManifest(config, (mod) => {
    mod.modResults = applyBackupRules(mod.modResults);
    return mod;
  });
  config = withDangerousMod(config, [
    'android',
    async (mod) => {
      const folder = path.join(await AndroidConfig.Paths.getResourceFolderAsync(mod.modRequest.projectRoot), 'xml');
      fs.mkdirSync(folder, { recursive: true });
      fs.writeFileSync(path.join(folder, `${BACKUP_RULES}.xml`), FULL_BACKUP_CONTENT_XML);
      fs.writeFileSync(path.join(folder, `${EXTRACTION_RULES}.xml`), DATA_EXTRACTION_RULES_XML);
      return mod;
    },
  ]);
  return withAppDelegate(config, (mod) => {
    if (mod.modResults.language !== 'swift') throw new Error('with-data-protection: expected a Swift AppDelegate');
    mod.modResults.contents = addBackupExclusion(mod.modResults.contents);
    return mod;
  });
};

module.exports = createRunOncePlugin(withDataProtection, 'with-data-protection', '1.0.0');
module.exports.applyBackupRules = applyBackupRules;
module.exports.addBackupExclusion = addBackupExclusion;
module.exports.DATA_EXTRACTION_RULES_XML = DATA_EXTRACTION_RULES_XML;
module.exports.FULL_BACKUP_CONTENT_XML = FULL_BACKUP_CONTENT_XML;
module.exports.DOMAINS = DOMAINS;
