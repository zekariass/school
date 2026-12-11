import { createRequire } from 'node:module';
import { join } from 'node:path';

import { describe, expect, it } from 'vitest';

const require = createRequire(import.meta.url);
const plugin = require(join(__dirname, '..', '..', '..', 'plugins', 'with-lesson-room.js')) as {
  hardenManifest: (manifest: Manifest) => Manifest;
  REMOVED_SERVICES: string[];
  BLOCKED_PERMISSIONS: string[];
};

interface Service {
  $: Record<string, string>;
}
interface Manifest {
  manifest: { $?: Record<string, string>; application?: { service?: Service[]; activity?: unknown[] }[] };
}

const KEEP_ALIVE = 'com.cloudflare.realtimekit.KeepAliveService';
const PROJECTION = 'com.cloudflare.realtimekit.WebRTCModule.MediaProjectionService';

/** A manifest as the two kit plugins leave it: both services added, with their foreground-service types. */
const afterKitPlugins = (): Manifest => ({
  manifest: {
    $: { 'xmlns:android': 'http://schemas.android.com/apk/res/android' },
    application: [
      {
        activity: [{ $: { 'android:name': '.MainActivity' } }],
        service: [
          { $: { 'android:name': 'expo.modules.SomethingElse' } },
          { $: { 'android:name': KEEP_ALIVE, 'android:enabled': 'true', 'android:exported': 'false', 'android:foregroundServiceType': 'camera|microphone|mediaPlayback' } },
          { $: { 'android:name': PROJECTION, 'android:exported': 'false', 'android:foregroundServiceType': 'mediaProjection' } },
        ],
      },
    ],
  },
});

describe('the lesson-room config plugin', () => {
  it('removes the keep-alive and the media-projection service the kit plugins added, and asks the merger to drop the libraries\' copies', () => {
    const result = plugin.hardenManifest(afterKitPlugins());
    const services = result.manifest.application![0]!.service!;
    for (const name of [KEEP_ALIVE, PROJECTION]) {
      const entries = services.filter((service) => service.$['android:name'] === name);
      expect(entries).toEqual([{ $: { 'android:name': name, 'tools:node': 'remove' } }]);
    }
    // No declaration with a foreground-service type is left.
    expect(services.filter((service) => service.$['android:foregroundServiceType'])).toEqual([]);
  });

  it('leaves every other service and the activities alone', () => {
    const result = plugin.hardenManifest(afterKitPlugins());
    const app = result.manifest.application![0]!;
    expect(app.service![0]).toEqual({ $: { 'android:name': 'expo.modules.SomethingElse' } });
    expect(app.activity).toEqual([{ $: { 'android:name': '.MainActivity' } }]);
  });

  it('declares the tools namespace the removals need, and keeps the other root attributes', () => {
    const result = plugin.hardenManifest(afterKitPlugins());
    expect(result.manifest.$).toEqual({ 'xmlns:android': 'http://schemas.android.com/apk/res/android', 'xmlns:tools': 'http://schemas.android.com/tools' });
  });

  it('is idempotent (a second run changes nothing) and works when there was nothing to remove', () => {
    const once = plugin.hardenManifest(afterKitPlugins());
    const twice = plugin.hardenManifest(JSON.parse(JSON.stringify(once)) as Manifest);
    expect(twice).toEqual(once);
    const bare = plugin.hardenManifest({ manifest: { application: [{}] } });
    expect(bare.manifest.application![0]!.service).toHaveLength(2);
    expect(plugin.hardenManifest({ manifest: {} }).manifest.application).toBeUndefined();
  });

  it('blocks the four foreground-service permissions that belong to those services', () => {
    expect(plugin.BLOCKED_PERMISSIONS.sort()).toEqual(
      ['android.permission.FOREGROUND_SERVICE_CAMERA', 'android.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK', 'android.permission.FOREGROUND_SERVICE_MEDIA_PROJECTION', 'android.permission.FOREGROUND_SERVICE_MICROPHONE'].sort(),
    );
    expect(plugin.REMOVED_SERVICES.sort()).toEqual([KEEP_ALIVE, PROJECTION].sort());
  });
});
