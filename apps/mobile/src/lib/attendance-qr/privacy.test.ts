import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join } from 'node:path';

import { describe, expect, it } from 'vitest';

const SRC = join(__dirname, '..', '..');
const ROOTS = [join(SRC, 'lib', 'attendance-qr'), join(SRC, 'components', 'attendance-qr'), join(SRC, 'app', 'attendance-qr')];
const SCREENS = [join(SRC, 'app', 'class', '[classId]', 'class-code.tsx'), join(SRC, 'app', 'class', '[classId]', 'scan-cards.tsx')];

function sources(dir: string): string[] {
  return readdirSync(dir).flatMap((name) => {
    const path = join(dir, name);
    if (statSync(path).isDirectory()) return sources(path);
    return /\.(ts|tsx)$/.test(name) && !/\.test\.ts$/.test(name) ? [path] : [];
  });
}

const files = [...ROOTS.flatMap(sources), ...SCREENS];
const text = (file: string) => readFileSync(file, 'utf8');
/** The source without its comments (a comment may talk about tokens; the code may not touch them). */
const code = (file: string) => text(file).replace(/\/\*[\s\S]*?\*\//g, '').replace(/^\s*\/\/.*$/gm, '');
const rel = (file: string) => file.slice(SRC.length);

/**
 * QR payloads, card tokens and rotating codes are secrets. The rules (CLAUDE.md, "QR check-in on the phone") are about what
 * the code must never do with them; these checks read the source and fail when somebody adds a way around them.
 */
describe('QR check-in privacy', () => {
  it('finds the QR code', () => {
    expect(files.length).toBeGreaterThan(20);
  });

  it('never writes anything to the phone: no key-value store, SQLite, SecureStore, file or cache write (the outbox is the one door, in lib/sync)', () => {
    const forbidden = [/@\/lib\/storage/, /async-storage/i, /expo-sqlite/, /expo-secure-store/, /@\/lib\/offline/, /@\/lib\/db/, /writeAsStringAsync|\.write\(|\.create\(|\.copy\(|\.move\(/];
    expect(files.filter((file) => forbidden.some((pattern) => pattern.test(text(file)))).map(rel)).toEqual([]);
  });

  it('never logs: no console call, no analytics', () => {
    expect(files.filter((file) => /\bconsole\.|analytics|Sentry|crashlytics/i.test(text(file))).map(rel)).toEqual([]);
  });

  it('uses the camera for reading only: no photo, video, recording, media library or location API anywhere', () => {
    const forbidden = [/takePictureAsync|recordAsync|CameraView[^>]*\bmode=["']video|useMicrophonePermissions|requestMicrophonePermissions|expo-media-library|expo-location|expo-image-picker|launchCameraAsync/];
    expect(files.filter((file) => forbidden.some((pattern) => pattern.test(text(file)))).map(rel)).toEqual([]);
  });

  it('never sends or reads a location', () => {
    expect(files.filter((file) => /latitude|longitude|geolocation|navigator\.geolocation|coords\b/i.test(text(file))).map(rel)).toEqual([]);
  });

  it('never puts a secret or text in a route: only ids (and the role word of the scan screen) go into params', () => {
    const allowed = new Set(['schoolId', 'classId', 'slot', 'subject', 'as']);
    const offenders: string[] = [];
    for (const file of files.filter((candidate) => candidate.endsWith('.tsx'))) {
      for (const match of text(file).matchAll(/params:\s*\{([^}]*)\}/g)) {
        for (const entry of match[1]!.split(',')) {
          const name = entry.split(':')[0]!.replace('...', '').trim();
          if (name && !allowed.has(name) && name !== 'params') offenders.push(`${rel(file)}: ${name}`);
        }
      }
    }
    expect(offenders).toEqual([]);
  });

  it('never hands a code, a payload or a token to a query: queries carry ids only, and the codes call is not a query', () => {
    const queries = code(join(SRC, 'lib', 'attendance-qr', 'queries.ts'));
    expect(queries).not.toMatch(/fetchCodes|payload|token/i);
    const display = code(join(SRC, 'components', 'attendance-qr', 'code-display.tsx'));
    expect(display).not.toMatch(/useQuery|setQueryData|queryClient/);
    for (const file of files) expect(text(file), rel(file)).not.toMatch(/setQueryData\([^)]*(payload|token|code)/);
  });

  it('keeps every query under the private root, in memory for minutes', () => {
    const queries = text(join(SRC, 'lib', 'attendance-qr', 'queries.ts'));
    expect(queries).toMatch(/gcTime: ATTENDANCE_QR_GC_MS/);
    expect(queries).toMatch(/queryKey: (methodsKey|sessionKey)\(/);
    const keys = text(join(SRC, 'lib', 'attendance-qr', 'keys.ts'));
    expect(keys).toMatch(/ATTENDANCE_QR_ROOT = 'attendance-qr'/);
  });

  it('wipes at sign-out and when the session ends, and the display wipes itself', () => {
    const session = text(join(SRC, 'lib', 'session', 'session-provider.tsx'));
    expect(session.match(/clearAttendanceQrMemory\(\)/g)).toHaveLength(2);
    expect(text(join(SRC, 'components', 'attendance-qr', 'code-display.tsx'))).toMatch(/registerAttendanceQrWiper/);
    expect(text(join(SRC, 'app', 'class', '[classId]', 'scan-cards.tsx'))).toMatch(/registerAttendanceQrWiper/);
    const runtime = text(join(SRC, 'lib', 'sync', 'runtime.ts'));
    expect(runtime).toMatch(/shredSealKey\(\)/);
  });

  it('the QR of the display is rendered from the window\'s payload only, never labelled with it', () => {
    const display = text(join(SRC, 'components', 'attendance-qr', 'code-display.tsx'));
    expect(display).toMatch(/<QRCode value=\{window\.payload\}/);
    // The accessible label of the picture is a fixed sentence, not the code.
    expect(display).toMatch(/accessibilityLabel=\{t\('mobile\.attendanceQr\.display\.qrLabel'\)\}/);
    expect(display).not.toMatch(/\{window\.(code|payload)\}\s*<\/Text>/);
  });
});
