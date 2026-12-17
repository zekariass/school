/**
 * Config plugin of the lesson room (M46 phone): keeps the video provider's SDK to what a one-to-one lesson needs.
 *
 * The two kit plugins (`@cloudflare/realtimekit-react-native`, `@cloudflare/react-native-webrtc`) and the libraries' own manifests
 * declare an Android keep-alive foreground service (camera, microphone, media playback) and a screen-share media-projection
 * service, with the foreground-service permissions that go with them. The app never keeps a lesson alive in the background (the
 * seat ends when the app is left) and never shares a screen, so none of it is wanted in a children's app. This plugin:
 *
 *  - removes both services from the app manifest (whatever the kit plugins added) and writes `tools:node="remove"` entries so the
 *    manifest merger also drops the copies that the libraries' own manifests bring in;
 *  - blocks the four foreground-service permissions that belong to them (`tools:node="remove"`, like `android.blockedPermissions`).
 *
 * It must be listed BEFORE the two kit plugins in `app.json`: Expo runs the manifest actions of the last listed plugin first, so
 * this one then sees (and cleans) what they added. `hardenManifest` is a pure function on the parsed manifest and is tested.
 */
const { AndroidConfig, createRunOncePlugin, withAndroidManifest } = require('@expo/config-plugins');

const REMOVED_SERVICES = ['com.cloudflare.realtimekit.KeepAliveService', 'com.cloudflare.realtimekit.WebRTCModule.MediaProjectionService'];

const BLOCKED_PERMISSIONS = [
  'android.permission.FOREGROUND_SERVICE_CAMERA',
  'android.permission.FOREGROUND_SERVICE_MICROPHONE',
  'android.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK',
  'android.permission.FOREGROUND_SERVICE_MEDIA_PROJECTION',
];

/**
 * @param {{ manifest: { $?: Record<string, string>, application?: Array<{ service?: Array<{ $: Record<string, string> }> }> } }} manifest
 * @returns the same manifest with the two services removed and a `tools:node="remove"` entry for each
 */
function hardenManifest(manifest) {
  const root = manifest.manifest;
  root.$ = { ...(root.$ ?? {}), 'xmlns:tools': 'http://schemas.android.com/tools' };
  const application = root.application?.[0];
  if (!application) return manifest;
  const kept = (application.service ?? []).filter((service) => !REMOVED_SERVICES.includes(service.$?.['android:name']));
  application.service = [...kept, ...REMOVED_SERVICES.map((name) => ({ $: { 'android:name': name, 'tools:node': 'remove' } }))];
  return manifest;
}

const withLessonRoom = (config) => {
  config = withAndroidManifest(config, (mod) => {
    mod.modResults = hardenManifest(mod.modResults);
    return mod;
  });
  return AndroidConfig.Permissions.withBlockedPermissions(config, BLOCKED_PERMISSIONS);
};

module.exports = createRunOncePlugin(withLessonRoom, 'with-lesson-room', '1.0.0');
module.exports.hardenManifest = hardenManifest;
module.exports.REMOVED_SERVICES = REMOVED_SERVICES;
module.exports.BLOCKED_PERMISSIONS = BLOCKED_PERMISSIONS;
