import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join } from 'node:path';

import { describe, expect, it } from 'vitest';

import { messages } from '@school/i18n';

const SRC = join(__dirname, '..', '..');
const MOBILE = join(SRC, '..');

function sources(path: string): string[] {
  if (statSync(path).isFile()) return [path];
  return readdirSync(path).flatMap((name) => {
    const child = join(path, name);
    if (statSync(child).isDirectory()) return sources(child);
    return /\.(ts|tsx)$/.test(name) && !/\.test\.tsx?$/.test(name) ? [child] : [];
  });
}

const FILES = [
  ...sources(join(SRC, 'lib', 'lessons')),
  ...sources(join(SRC, 'components', 'lessons')),
  ...sources(join(SRC, 'app', 'tutor-classroom')),
  ...sources(join(SRC, 'app', 'tutor-directory', 'lesson')),
  ...sources(join(SRC, 'app', 'tutor-directory', 'lesson-payment')),
  ...sources(join(SRC, 'app', 'tutor-directory', 'book')),
  ...sources(join(SRC, 'app', 'tutor-directory', 'receipt')),
  join(SRC, 'app', 'tutor-directory', 'lessons.tsx'),
  join(SRC, 'app', 'tutor-services', 'lessons.tsx'),
  join(SRC, 'app', 'tutor-services', 'wallet.tsx'),
];
const text = (file: string) => readFileSync(file, 'utf8');
const rel = (file: string) => file.slice(SRC.length);
/** The code without comments (a comment may say what the code must not do). */
const code = (file: string) =>
  text(file)
    .split('\n')
    .filter((line) => !/^\s*(\*|\/\/|\/\*)/.test(line))
    .join('\n');
const offenders = (pattern: RegExp, files: string[] = FILES) => files.filter((file) => pattern.test(code(file))).map(rel);

const ROOM = join(SRC, 'components', 'lessons', 'room', 'realtime-room.tsx');
const LOAD = join(SRC, 'components', 'lessons', 'room', 'load-room.ts');
const CLASSROOM_VIEW = join(SRC, 'components', 'lessons', 'classroom-view.tsx');

describe('individual lessons privacy (a child\'s first name, a tutor, a price, a join token)', () => {
  it('finds the code', () => {
    expect(FILES.length).toBeGreaterThan(30);
  });

  it('writes nothing to the phone and logs nothing', () => {
    expect(offenders(/@\/lib\/storage|async-storage|expo-sqlite|expo-secure-store|expo-file-system|@\/lib\/offline|@\/lib\/db|\bconsole\./)).toEqual([]);
  });

  it('opens no mail, call or page from a lesson\'s data: the in-app browser opens only the payment link, from one place', () => {
    expect(offenders(/Linking|mailto:|tel:|<WebView/)).toEqual([]);
    expect(offenders(/WebBrowser/)).toEqual(['/components/lessons/use-lesson-pay.ts']);
    expect(code(join(SRC, 'components', 'lessons', 'use-lesson-pay.ts'))).toMatch(/open: \(url\) => WebBrowser\.openBrowserAsync\(url\)/);
  });

  it('keeps every query short-lived and in memory, and every mutation out of the mutation cache', () => {
    const queries = text(join(SRC, 'lib', 'lessons', 'queries.ts'));
    expect(queries).toMatch(/const MEMORY = \{ gcTime: TUTORING_GC_MS, networkMode: 'online', retry: false \}/);
    const mutations = FILES.flatMap((file) => [...text(file).matchAll(/useMutation\(\{\s*([^\n]{0,60})/g)].map((match) => `${rel(file)}: ${match[1]}`));
    expect(mutations.length).toBeGreaterThanOrEqual(6);
    expect(mutations.filter((line) => !/gcTime: 0/.test(line))).toEqual([]);
  });

  it('puts only ids, an instant, a length and a plain seat flag into a route, never a name, a child, a price or a token', () => {
    const allowed = new Set(['tutorId', 'serviceId', 'start', 'minutes', 'bookingId', 'paymentId', 'watch', 'host']);
    const bad: string[] = [];
    for (const file of FILES.filter((candidate) => candidate.endsWith('.tsx'))) {
      for (const match of code(file).matchAll(/params:\s*\{([^{}]*)\}/g)) {
        for (const entry of match[1]!.split(',')) {
          const name = entry.split(':')[0]!.trim();
          if (name && !allowed.has(name)) bad.push(`${rel(file)} ${name}`);
        }
      }
    }
    expect(bad).toEqual([]);
    const withToken = FILES.flatMap((file) => code(file).split('\n').filter((line) => /token/i.test(line) && /router\.|pathname|params|href/.test(line)).map((line) => `${rel(file)}: ${line.trim()}`));
    expect(withToken).toEqual([]);
  });

  it('never puts a child, a tutor or a price into the title of a screen or a notification', () => {
    expect(offenders(/setOptions\(|Notifications\.|scheduleNotification/)).toEqual([]);
  });

  it('shows no picture of a child or a tutor (nothing to ask a large variant for)', () => {
    expect(offenders(/variant=["']MEDIUM["']|useMediaUrl|<MediaImage|<Image\b|<FeedImage|<Avatar/)).toEqual([]);
  });

  it('sends an Idempotency-Key only on the hold (cancel, dispute and join carry none)', () => {
    const requests = text(join(SRC, 'lib', 'lessons', 'requests.ts'));
    expect(requests.match(/'Idempotency-Key'/g)).toHaveLength(1);
    expect(requests).toMatch(/createBooking[\s\S]*'Idempotency-Key'/);
    expect(offenders(/Idempotency-Key/, FILES.filter((file) => !file.endsWith('requests.ts')))).toEqual([]);
  });

  it('does arithmetic on no amount (the API\'s minor units are written, never computed)', () => {
    expect(offenders(/\w*Minor\)?\s*[-+*/]\s*[\w(]|[\w)]\s*[-+*/]\s*\w+\.\w*Minor/)).toEqual([]);
  });

  it('is cleared at sign-out with the other private roots', () => {
    const session = text(join(SRC, 'lib', 'session', 'session-provider.tsx'));
    expect(session.match(/clearTutoringMemory\(queryClient\)/g)).toHaveLength(2);
    expect(text(join(SRC, 'lib', 'tutoring', 'runtime.ts'))).toMatch(/clearLessonPayments\(\)/);
  });

  it('polls the held booking at a rate the data saver slows down', () => {
    expect(text(join(SRC, 'lib', 'lessons', 'queries.ts'))).toMatch(/scaledInterval\(holdRemainingMs\(booking\.holdExpiresAt, Date\.now\(\)\) <= 0 \? HOLD_CHECK_MS : HOLD_REFRESH_MS, getDataSaver\(\)\)/);
  });
});

describe('the join token (a credential)', () => {
  it('is asked for in one place, in a mutation that is never cached', () => {
    expect(offenders(/\bjoinBooking\(|joinLessonAsHost\(/, FILES.filter((file) => !file.endsWith('requests.ts')))).toEqual(['/components/lessons/classroom-view.tsx']);
    const view = code(CLASSROOM_VIEW);
    // One mutation asks for the seat; a group class's room (M47) asks `POST /tutoring/group-sessions/{id}/join` from the same one.
    expect(view).toMatch(/useMutation\(\{\s*gcTime: 0,\s*networkMode: 'always',\s*mutationFn: \(\) => \(group \? joinGroupSession\(bookingId, seat === 'watch'\) : joinBooking\(bookingId, seat === 'watch'\)\)/);
    expect(offenders(/\bjoinGroupSession\(/, FILES.filter((file) => !file.endsWith('requests.ts')))).toEqual(['/components/lessons/classroom-view.tsx']);
    expect(view).toMatch(/join\.reset\(\)/);
  });

  it('is read from the answer in one place and held in one component\'s state only', () => {
    const readers = FILES.flatMap((file) => [...code(file).matchAll(/\bticket\.token\b|\.token\b/g)].map(() => rel(file)));
    expect(readers).toEqual(['/components/lessons/classroom-view.tsx']);
    const view = code(CLASSROOM_VIEW);
    expect(view.match(/useState<string \| null>\(null\)/g)).toHaveLength(1);
    expect(view).toMatch(/onTokenTaken=\{dropToken\}/);
  });

  it('is handed to the kit once and cleared from the room\'s own copy at once', () => {
    const room = code(ROOM);
    expect(room.match(/initMeeting\(/g)).toHaveLength(1);
    expect(room).toMatch(/tokenRef\.current = ''/);
    expect(room).toMatch(/callbacks\.current\.onTokenTaken\(\)/);
    const session = code(join(SRC, 'lib', 'lessons', 'room-session.ts'));
    expect(session.match(/roomOptions\(/g)).toHaveLength(1);
    // Only while the screen is in front.
    expect(session.indexOf('deps.isFocused()')).toBeGreaterThan(-1);
    expect(session.indexOf('deps.isFocused()')).toBeLessThan(session.indexOf('roomOptions('));
  });

  it('is never a query, a key, a toast or a log (no query reads the join endpoint)', () => {
    expect(offenders(/useQuery\([^)]*join|queryKey:[^\n]*token|queryClient\.setQueryData\([^)]*ticket/)).toEqual([]);
  });
});

describe('the classroom: only the core of the provider\'s kit, with nothing between participants', () => {
  it('imports the kit in one file and loads it lazily from one place', () => {
    expect(offenders(/@cloudflare\//)).toEqual(['/components/lessons/room/realtime-room.tsx']);
    expect(offenders(/\brequire\(/)).toEqual(['/components/lessons/room/load-room.ts']);
    expect(code(LOAD)).toMatch(/require\('\.\/realtime-room'\)/);
    expect(offenders(/load-room/, FILES.filter((file) => file !== CLASSROOM_VIEW && !file.endsWith('realtime-room.tsx') && !file.endsWith('load-room.ts')))).toEqual([]);
    expect(code(CLASSROOM_VIEW)).toMatch(/loadRealtimeRoom\(\)/);
  });

  it('uses no ready-made UI of the kit and no module of it that carries messages, files, polls, plugins or recordings', () => {
    const pkg = JSON.parse(text(join(MOBILE, 'package.json'))) as { dependencies: Record<string, string> };
    expect(Object.keys(pkg.dependencies).filter((name) => /realtimekit-react-native-ui|react-native-fs|react-native-webview|file-viewer|sound-player|documents\/picker/.test(name))).toEqual([]);
    expect(pkg.dependencies['@cloudflare/realtimekit-react-native']).toMatch(/^\d/);
    expect(pkg.dependencies['@cloudflare/react-native-webrtc']).toMatch(/^\d/);
    expect(code(ROOM)).not.toMatch(/\.(chat|polls|plugins|recording|livestream|ai|stage|connectedMeetings)\b|enableScreenShare|sendTextMessage|startRecording|\.broadcast/);
  });

  it('ends the seat on every exit and starts nothing on', () => {
    const room = code(ROOM);
    expect(room).toMatch(/createRoomSession</);
    expect(room).toMatch(/isFocused: \(\) => navigation\.isFocused\(\)/);
    expect(room).toMatch(/session\.dispose\(\)/);
    expect(room).toMatch(/useFocusEffect\(useCallback\(\(\) => \(\) => leave\(\), \[leave\]\)\)/);
    expect(room).toMatch(/AppState\.addEventListener\('change'/);
    expect(room).toMatch(/createBackgroundGuard\(/);
    expect(room).toMatch(/self\.on\('roomLeft'/);
    expect(room).toMatch(/removeListener\('roomLeft'/);
    expect(room).toMatch(/onPress=\{onLeave\}/);
    expect(room).toMatch(/useRealtimeKitClient\(CLIENT_PARAMS\)/);
    expect(room).toMatch(/activateKeepAwakeAsync\('lesson'\)/);
    expect(room).toMatch(/deactivateKeepAwake\('lesson'\)/);
  });

  it('asks the system for the camera and the microphone nowhere itself: the kit asks when the person turns one on', () => {
    expect(offenders(/requestPermission|PermissionsAndroid|getUserMedia|expo-camera|expo-image-picker|expo-audio/)).toEqual([]);
    expect(code(ROOM)).toMatch(/enableAudio\(\)/);
    expect(code(ROOM)).toMatch(/enableVideo\(\)/);
  });

  it('shows a placeholder for the simulated provider and "update the app" when the kit is absent', () => {
    const view = code(CLASSROOM_VIEW);
    expect(view).toMatch(/isSimulatedProvider\(held\.provider\)/);
    expect(view).toMatch(/kitAvailable: kit !== null/);
    expect(view).toMatch(/phase === 'update'/);
  });

  it('shows no name, token or room reference in a screen reader label or a title beyond the people in the room', () => {
    expect(offenders(/roomRef|expiresAt/, [CLASSROOM_VIEW, ROOM])).toEqual([]);
  });
});

describe('the native configuration of the classroom', () => {
  const app = JSON.parse(text(join(MOBILE, 'app.json'))) as { expo: { plugins: (string | [string, Record<string, unknown>])[]; ios: { infoPlist: Record<string, unknown> }; android: { blockedPermissions: string[] } } };
  const names = app.expo.plugins.map((plugin) => (Array.isArray(plugin) ? plugin[0] : plugin));

  it('adds the core kit and its WebRTC module, and no ready-made UI', () => {
    expect(names).toContain('@cloudflare/realtimekit-react-native');
    expect(names).toContain('@cloudflare/react-native-webrtc');
    expect(names.filter((name) => /realtimekit-react-native-ui/.test(name))).toEqual([]);
  });

  it('asks for no photo library through the kit, and says what the microphone is for', () => {
    const kit = app.expo.plugins.find((plugin) => Array.isArray(plugin) && plugin[0] === '@cloudflare/realtimekit-react-native') as [string, Record<string, unknown>];
    expect(kit[1].libraryPermission).toBe(false);
    expect(String(kit[1].microphonePermission)).toMatch(/online lesson/);
    expect(String(kit[1].cameraPermission)).toMatch(/online lesson/);
  });

  it('declares no background mode (the lesson ends when the app is left) and drops the storage, overlay, location, Bluetooth and capture permissions the kit adds (D38: no location)', () => {
    expect(app.expo.ios.infoPlist.UIBackgroundModes).toEqual([]);
    expect(app.expo.android.blockedPermissions).toEqual(
      expect.arrayContaining([
        'android.permission.WRITE_EXTERNAL_STORAGE',
        'android.permission.READ_EXTERNAL_STORAGE',
        'android.permission.SYSTEM_ALERT_WINDOW',
        'android.permission.ACCESS_FINE_LOCATION',
        'android.permission.ACCESS_COARSE_LOCATION',
        'android.permission.CAPTURE_VIDEO_OUTPUT',
        'android.permission.BLUETOOTH',
        'android.permission.BLUETOOTH_CONNECT',
      ]),
    );
  });

  it('lists the lesson-room plugin before the two kit plugins (the last listed runs first, so this one then cleans what they added)', () => {
    const at = (name: string) => names.indexOf(name);
    expect(at('./plugins/with-lesson-room')).toBeGreaterThan(-1);
    expect(at('./plugins/with-lesson-room')).toBeLessThan(at('@cloudflare/react-native-webrtc'));
    expect(at('./plugins/with-lesson-room')).toBeLessThan(at('@cloudflare/realtimekit-react-native'));
  });

  it('says only the camera and the microphone in the join explanation (Bluetooth is blocked and the kit treats it as not granted)', () => {
    const note = (messages.en as unknown as { mobile: { lessons: { classroom: { permissionNote: string } } } }).mobile.lessons.classroom.permissionNote;
    expect(note).toMatch(/camera/);
    expect(note).toMatch(/microphone/);
    expect(note).not.toMatch(/bluetooth|location|storage|photos|files/i);
  });
});
