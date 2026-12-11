import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join } from 'node:path';

import { QueryClient } from '@tanstack/query-core';
import { describe, expect, it } from 'vitest';

import { TUTORING_ROOT } from '@/lib/tutoring/keys';

import { hk } from './keys';

const SRC = join(__dirname, '..', '..');

function sources(path: string): string[] {
  if (statSync(path).isFile()) return [path];
  return readdirSync(path).flatMap((name) => {
    const child = join(path, name);
    if (statSync(child).isDirectory()) return sources(child);
    return /\.(ts|tsx)$/.test(name) && !/\.test\.tsx?$/.test(name) ? [child] : [];
  });
}

const FILES = [
  ...sources(join(SRC, 'lib', 'home')),
  ...sources(join(SRC, 'components', 'home')),
  ...sources(join(SRC, 'app', 'tutor-directory', 'home-requests')),
  ...sources(join(SRC, 'app', 'tutor-services', 'home-requests')),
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

const REVEAL = join(SRC, 'components', 'home', 'address-reveal.tsx');
const FORM = join(SRC, 'components', 'home', 'address-form.tsx');
const REQUESTS = join(SRC, 'lib', 'home', 'requests.ts');

describe('home tutorials privacy (a child\'s first name, the family\'s words, a home address)', () => {
  it('finds the code', () => {
    expect(FILES.length).toBeGreaterThan(20);
  });

  it('writes nothing to the phone and logs nothing', () => {
    expect(offenders(/@\/lib\/storage|async-storage|expo-sqlite|expo-secure-store|expo-file-system|@\/lib\/offline|@\/lib\/db|\bconsole\./)).toEqual([]);
  });

  it('copies, shares, prints, opens or sends nothing out of a request (no clipboard, share sheet, print, mail, call, map or link)', () => {
    expect(offenders(/Clipboard|Share\b|expo-sharing|expo-print|expo-linking|Linking|mailto:|tel:|geo:|maps\.|WebBrowser|<WebView|expo-location|expo-contacts/)).toEqual([]);
  });

  it('puts only the request id into a route, never a name, an area, a time, a word of the family or an address', () => {
    const bad: string[] = [];
    for (const file of FILES.filter((candidate) => candidate.endsWith('.tsx'))) {
      for (const match of code(file).matchAll(/params:\s*\{([^{}]*)\}/g)) {
        for (const entry of match[1]!.split(',')) {
          const name = entry.split(':')[0]!.trim();
          if (name && name !== 'requestId') bad.push(`${rel(file)} ${name}`);
        }
      }
    }
    expect(bad).toEqual([]);
    expect(offenders(/router\.[a-z]+\(\s*[`'"][^`'"]*\?/)).toEqual([]);
    expect(offenders(/pathname:[^\n]*address/i)).toEqual([]);
  });

  it('never puts a child, a tutor, a family or an address into the title of a screen or a notification', () => {
    expect(offenders(/setOptions\(|Notifications\.|scheduleNotification|useNavigation/)).toEqual([]);
  });

  it('shows no picture of a child or a tutor', () => {
    expect(offenders(/variant=["']MEDIUM["']|useMediaUrl|<MediaImage|<Image\b|<FeedImage|<Avatar/)).toEqual([]);
  });

  it('has no price, currency or payment anywhere on a home screen', () => {
    expect(offenders(/priceMinor|currencyCode|formatMoney|useMoney|Minor\b|createPayment|payments?\//i)).toEqual([]);
  });

  it('keeps every query short-lived and in memory, and every mutation out of the mutation cache', () => {
    const queries = text(join(SRC, 'lib', 'home', 'queries.ts'));
    expect(queries).toMatch(/const MEMORY = \{ gcTime: TUTORING_GC_MS, networkMode: 'online', retry: false \}/);
    const mutations = FILES.flatMap((file) => [...text(file).matchAll(/useMutation\(\{?\s*([^\n]{0,60})/g)].map((match) => `${rel(file)}: ${match[1]}`));
    expect(mutations.length).toBeGreaterThanOrEqual(3);
    expect(mutations.filter((line) => !/gcTime: 0|address(Read|Save)Options\(/.test(line))).toEqual([]);
  });

  it('never waits for the network with a family\'s words or address in hand: every mutation is networkMode always (offline it fails, is shown and reset; it is not paused with its variables)', () => {
    const blocks = FILES.flatMap((file) => [...text(file).matchAll(/useMutation\(\{[\s\S]{0,220}/g)].map((match) => `${rel(file)}: ${match[0]}`));
    expect(blocks.length).toBeGreaterThanOrEqual(1);
    expect(blocks.filter((block) => !/networkMode: 'always'/.test(block))).toEqual([]);
    expect(code(join(SRC, 'lib', 'home', 'address.ts')).match(/networkMode: 'always'/g)).toHaveLength(2);
  });

  it('sends an Idempotency-Key only on the request itself', () => {
    const requests = text(REQUESTS);
    expect(requests.match(/'Idempotency-Key'/g)).toHaveLength(1);
    expect(requests).toMatch(/createHomeRequest[\s\S]*'Idempotency-Key'/);
    expect(offenders(/Idempotency-Key/, FILES.filter((file) => file !== REQUESTS))).toEqual([]);
  });

  it('is cleared at sign-out with the other tutoring memory (every home key is under the tutoring root)', () => {
    const client = new QueryClient();
    for (const key of [hk.familyOne('r'), hk.tutorOne('r'), hk.familyList('PROPOSED'), hk.tutorList(undefined), hk.familyProbe]) client.setQueryData(key, { requirements: 'Zz-canary requirements' });
    // What `clearTutoringMemory` does to the cache: it removes everything under the tutoring root.
    client.removeQueries({ queryKey: [TUTORING_ROOT] });
    expect(client.getQueryCache().getAll()).toEqual([]);
    expect(text(join(SRC, 'lib', 'tutoring', 'runtime.ts'))).toMatch(/client\.removeQueries\(\{ queryKey: \[TUTORING_ROOT\] \}\)/);
    const session = text(join(SRC, 'lib', 'session', 'session-provider.tsx'));
    expect(session.match(/clearTutoringMemory\(queryClient\)/g)).toHaveLength(2);
  });
});

describe('the address (the most sensitive field of the marketplace)', () => {
  it('is read in one place only: the reveal\'s mutation', () => {
    expect(offenders(/\breadFamilyAddress\b|\breadTutorAddress\b/, FILES.filter((file) => file !== REQUESTS))).toEqual([rel(REVEAL)]);
    const reveal = code(REVEAL);
    expect(reveal).toMatch(/useMutation\(addressReadOptions\(/);
    expect(reveal.match(/readFamilyAddress/g)).toHaveLength(2);
  });

  it('is given in one place only: the address form, through a mutation that is reset after every outcome', () => {
    expect(offenders(/\bputAddress\b/, FILES.filter((file) => file !== REQUESTS))).toEqual([rel(FORM)]);
    const form = code(FORM);
    expect(form).toMatch(/useMutation\(addressSaveOptions\(/);
    expect(form).toMatch(/saveAddressThrough\(\{ run: save\.mutateAsync, reset: save\.reset \}/);
    // The typed text is dropped the moment it was saved.
    expect(form).toMatch(/setText\(''\)/);
  });

  it('is never a query: no hook reads an address endpoint, and no key or cached value names one', () => {
    expect(offenders(/useQuery\([^)]*[Aa]ddress|useInfiniteQuery\([^)]*[Aa]ddress|queryKey:[^\n]*[Aa]ddress|setQueryData\([^)]*[Aa]ddress|fetchQuery\([^)]*[Aa]ddress|prefetchQuery\([^)]*[Aa]ddress/)).toEqual([]);
    expect(code(REQUESTS).match(/\/address/g)).toHaveLength(3);
  });

  it('is copied into one component\'s state, the mutation reset at once, and shown from that state only', () => {
    const reveal = code(REVEAL);
    expect(reveal).toMatch(/setShown\(toShown\(answer\)\)/);
    expect(reveal).toMatch(/read\.reset\(\)/);
    expect(reveal.match(/useState<ShownAddress \| null>/g)).toHaveLength(1);
    // The text appears in one place of the screen: the reveal, from its own state.
    expect(offenders(/shown\.address|\.address\b(?!Shared|Given|Not)/, FILES.filter((file) => file !== REVEAL && !file.endsWith('address.ts') && !file.endsWith('requests.ts') && !file.endsWith('address-form.tsx') && !file.endsWith('rules.ts')))).toEqual([]);
  });

  it('goes from the screen after two minutes, on leaving the foreground, on losing focus and when the component goes', () => {
    const reveal = code(REVEAL);
    expect(reveal).toMatch(/setTimeout\(hide, shownForMs\(shown\.readableUntil, Date\.now\(\)\)\)/);
    expect(reveal).toMatch(/AppState\.addEventListener\('change'/);
    expect(reveal).toMatch(/dropsAddressIn\(state\)/);
    expect(reveal).toMatch(/useFocusEffect\(\s*useCallback\(\(\) => \{\s*focused\.current = true;\s*return \(\) => \{\s*focused\.current = false;\s*hide\(\);/);
    expect(reveal).toMatch(/clearTimeout\(timer\)/);
    expect(reveal).toMatch(/focused\.current && AppState\.currentState === 'active'/);
    expect(reveal).toMatch(/subscription\.remove\(\)/);
  });

  it('is shown with screenshots and recordings blocked, only while it is on the screen', () => {
    const reveal = code(REVEAL);
    expect(reveal).toMatch(/from 'expo-screen-capture'/);
    expect(reveal).toMatch(/usePreventScreenCapture\('home-address'\)/);
    // The guard is rendered inside the branch that shows the address, so the block ends with it.
    expect(reveal).toMatch(/\{shown \? \([\s\S]*<CaptureGuard \/>/);
    expect(reveal.match(/usePreventScreenCapture\(/g)).toHaveLength(1);
  });

  it('adds no permission with the screen-capture package: only the blocker is used, never the screenshot listener, so its media and detection permissions are blocked', () => {
    const app = JSON.parse(text(join(SRC, '..', 'app.json'))) as { expo: { android: { blockedPermissions: string[] }; plugins: (string | [string, unknown])[] } };
    expect(app.expo.android.blockedPermissions).toEqual(expect.arrayContaining(['android.permission.READ_EXTERNAL_STORAGE', 'android.permission.READ_MEDIA_IMAGES', 'android.permission.DETECT_SCREEN_CAPTURE']));
    expect(offenders(/addScreenshotListener|useScreenshot|addScreenRecordingListener|requestPermissionsAsync/, [REVEAL])).toEqual([]);
    const pkg = JSON.parse(text(join(SRC, '..', 'package.json'))) as { dependencies: Record<string, string> };
    expect(pkg.dependencies['expo-screen-capture']).toMatch(/^~?\d/);
  });

  it('is read out by a screen reader only when it is focused, never announced by itself', () => {
    const reveal = code(REVEAL);
    expect(reveal).not.toMatch(/accessibilityLiveRegion/);
    expect(reveal).toMatch(/accessibilityLabel=\{`\$\{t\('mobile\.home\.address\.shownLabel'\)\}: \$\{shown\.address\}`\}/);
    expect(offenders(/useAnnounce\([^)]*(address|requesterName)/i)).toEqual([]);
  });

  it('is cleared from the form too when the app leaves the foreground', () => {
    const form = code(FORM);
    expect(form).toMatch(/AppState\.addEventListener\('change'/);
    expect(form).toMatch(/dropsAddressIn\(state\)/);
  });

  it('is typed in a field that is not remembered, suggested or autofilled', () => {
    const form = code(FORM);
    expect(form).toMatch(/autoComplete="off"/);
    expect(form).toMatch(/autoCorrect=\{false\}/);
    expect(form).toMatch(/importantForAutofill="no"/);
    expect(form).toMatch(/textContentType="none"/);
  });

  it('is shown by the tutor only with the API\'s flags, and the requesting adult\'s name only inside the reveal', () => {
    const detail = code(join(SRC, 'components', 'home', 'tutor-request-detail.tsx'));
    expect(detail).toMatch(/caps\?\.canReadAddress && request\.addressShared/);
    expect(offenders(/requesterName/, FILES.filter((file) => !file.endsWith('address.ts') && file !== REVEAL))).toEqual([]);
    const family = code(join(SRC, 'components', 'home', 'family-request-detail.tsx'));
    expect(family).toMatch(/caps\?\.canReadAddress && request\.addressGiven/);
  });

  it('is asked for no more than the API\'s own words: a 503 for a missing key and any 404 are fixed sentences', () => {
    const parts = code(join(SRC, 'components', 'home', 'parts.tsx'));
    expect(parts).toMatch(/kind === 'notAvailable'/);
    expect(parts).toMatch(/kind === 'keyMissing'/);
  });
});
