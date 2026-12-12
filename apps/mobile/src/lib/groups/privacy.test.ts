import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join } from 'node:path';

import { describe, expect, it } from 'vitest';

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
  ...sources(join(SRC, 'lib', 'groups')),
  ...sources(join(SRC, 'components', 'groups')),
  ...sources(join(SRC, 'app', 'tutor-directory', 'group-class')),
  ...sources(join(SRC, 'app', 'tutor-directory', 'group-enrolments')),
  ...sources(join(SRC, 'app', 'tutor-directory', 'group-payment')),
  ...sources(join(SRC, 'app', 'tutor-directory', 'group-places')),
  ...sources(join(SRC, 'app', 'tutor-directory', 'group-receipt')),
  ...sources(join(SRC, 'app', 'tutor-classroom', 'group')),
  ...sources(join(SRC, 'app', 'tutor-services', 'group-sections')),
  join(SRC, 'app', 'tutor-directory', 'group-classes.tsx'),
  join(SRC, 'app', 'tutor-services', 'group-classes.tsx'),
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

const CLASSROOM_VIEW = join(SRC, 'components', 'lessons', 'classroom-view.tsx');
const ROOM = join(SRC, 'components', 'lessons', 'room', 'realtime-room.tsx');

describe('group classes privacy (a child\'s first name, a tutor, a price, a join token)', () => {
  it('finds the code', () => {
    expect(FILES.length).toBeGreaterThan(25);
  });

  it('writes nothing to the phone and logs nothing', () => {
    expect(offenders(/@\/lib\/storage|async-storage|expo-sqlite|expo-secure-store|expo-file-system|@\/lib\/offline|@\/lib\/db|\bconsole\./)).toEqual([]);
  });

  it('opens no mail, call or page from a class\'s data (the payment link is opened by the lessons\' hook, from one place)', () => {
    expect(offenders(/Linking|mailto:|tel:|<WebView|WebBrowser/)).toEqual([]);
  });

  it('keeps every query short-lived and in memory, and every mutation out of the mutation cache and off the offline queue', () => {
    const queries = text(join(SRC, 'lib', 'groups', 'queries.ts'));
    expect(queries).toMatch(/const MEMORY = \{ gcTime: GROUPS_GC_MS, networkMode: 'online', retry: false \}/);
    const mutations = FILES.flatMap((file) => [...text(file).matchAll(/useMutation\(\{\s*([^\n]{0,80})\n?\s*([^\n]{0,60})/g)].map((match) => `${rel(file)}: ${match[1]} ${match[2]}`));
    expect(mutations.length).toBeGreaterThanOrEqual(10);
    expect(mutations.filter((line) => !/gcTime: 0/.test(line))).toEqual([]);
  });

  it('makes the sensitive writes (hold, add myself, cancel, class, weekly time) fail at once when offline', () => {
    for (const name of ['enrol-view.tsx', 'cancel-sheet.tsx', 'class-sheet.tsx', 'section-sheets.tsx', 'tutor-groups-view.tsx', 'tutor-section-detail.tsx']) {
      const source = code(join(SRC, 'components', 'groups', name));
      const mutations = source.match(/useMutation\(\{/g)?.length ?? 0;
      const always = source.match(/networkMode: 'always'/g)?.length ?? 0;
      expect(always, name).toBe(mutations);
    }
  });

  it('makes the join (a credential) fail at once when offline, for a lesson and a group class alike', () => {
    expect(code(CLASSROOM_VIEW)).toMatch(/useMutation\(\{\s*gcTime: 0,\s*networkMode: 'always',\s*mutationFn: \(\) => \(group \?/);
  });

  it('puts only ids and a plain seat flag into a route, never a name, a child, a price or a token', () => {
    const allowed = new Set(['classId', 'section', 'enrolmentId', 'sessionId', 'sectionId', 'paymentId', 'placeId', 'tutorId', 'watch', 'host']);
    const bad: string[] = [];
    for (const file of FILES.filter((candidate) => candidate.endsWith('.tsx'))) {
      for (const match of code(file).matchAll(/params:\s*\{([^{}]*)\}/g)) {
        for (const entry of match[1]!.split(',')) {
          const name = entry.split(':')[0]!.trim();
          if (name && !allowed.has(name)) bad.push(`${rel(file)} ${name}`);
        }
      }
      for (const match of code(file).matchAll(/useLocalSearchParams<\{([^}]*)\}>/g)) {
        for (const entry of match[1]!.split(';')) {
          const name = entry.split(':')[0]!.replace('?', '').trim();
          if (name && !allowed.has(name)) bad.push(`${rel(file)} ${name}`);
        }
      }
    }
    expect(bad).toEqual([]);
    const withToken = FILES.flatMap((file) => code(file).split('\n').filter((line) => /token/i.test(line) && /router\.|pathname|params|href/.test(line)).map((line) => `${rel(file)}: ${line.trim()}`));
    expect(withToken).toEqual([]);
  });

  it('never puts a child, a tutor or a price into the title of a screen or a notification', () => {
    expect(offenders(/setOptions\(|Notifications\.|scheduleNotification|generateMetadata/)).toEqual([]);
  });

  it('asks for no larger picture than a screen needs (THUMB in lists, SMALL on the class) and never reads a signed link itself', () => {
    expect(offenders(/variant=["']MEDIUM["']|useMediaUrl|<Avatar/)).toEqual([]);
    const images = FILES.flatMap((file) => [...code(file).matchAll(/<FeedImage[^>]*?variant=(?:\{([^}]*)\}|"(\w+)")/g)].map((match) => `${rel(file)} ${match[1] ?? match[2]}`));
    expect(images.length).toBeGreaterThanOrEqual(2);
    for (const line of images) expect(line).toMatch(/THUMB|SMALL|large/);
  });

  it('sends an Idempotency-Key only on the four creates: the hold, a request for a place, a class and a weekly time', () => {
    const requests = text(join(SRC, 'lib', 'groups', 'requests.ts'));
    expect(requests.match(/'Idempotency-Key'/g)).toHaveLength(4);
    for (const name of ['holdEnrolment', 'requestPlace', 'createClass', 'createSection']) expect(requests).toMatch(new RegExp(`${name} = [\\s\\S]{0,260}'Idempotency-Key'`));
    expect(offenders(/Idempotency-Key/, FILES.filter((file) => !file.endsWith('requests.ts')))).toEqual([]);
  });

  it('keeps one key per unchanged body: a hold, a class and a time reuse their attempt and renew it after an answer', () => {
    for (const name of ['enrol-view.tsx', 'class-sheet.tsx', 'section-sheets.tsx']) {
      const source = code(join(SRC, 'components', 'groups', name));
      expect(source, name).toMatch(/attemptFor\(attempt\.current, body, randomUUID\)/);
      expect(source, name).toMatch(/holdAttemptAfter\(current,/);
    }
  });

  it('does arithmetic on no amount (the API\'s minor units are written, never computed)', () => {
    expect(offenders(/\w*Minor\)?\s*[-+*/]\s*[\w(]|[\w)]\s*[-+*/]\s*\w+\.\w*Minor/)).toEqual([]);
  });

  it('uploads a class picture in the tutor\'s own USER context (the API refuses one without it)', () => {
    const sheet = code(join(SRC, 'components', 'groups', 'class-sheet.tsx'));
    expect(sheet).toMatch(/classImageTarget\(me\.data\?\.id\)/);
    expect(sheet).not.toMatch(/target: \{ purpose: 'GROUP_CLASS' \}/);
    expect(code(join(SRC, 'components', 'media', 'use-photo-uploads.ts'))).toMatch(/context: \{ type: 'USER'; id: string \}/);
  });

  it('is cleared at sign-out with the other private roots', () => {
    const session = text(join(SRC, 'lib', 'session', 'session-provider.tsx'));
    expect(session.match(/clearTutoringMemory\(queryClient\)/g)).toHaveLength(2);
    const runtime = text(join(SRC, 'lib', 'tutoring', 'runtime.ts'));
    expect(runtime).toMatch(/clearGroupPayments\(\)/);
    expect(runtime).toMatch(/clearGroupsOff\(\)/);
  });

  it('polls a held enrolment at a rate the data saver slows down', () => {
    expect(text(join(SRC, 'lib', 'groups', 'queries.ts'))).toMatch(/scaledInterval\(groupPayStepOf\(enrolment, Date\.now\(\)\) === 'checking' \? GROUP_CHECK_MS : GROUP_POLL_MS, getDataSaver\(\)\)/);
  });

  it('does not probe while group classes are known to be off (the switch, the tutor\'s tab)', () => {
    const queries = code(join(SRC, 'lib', 'groups', 'queries.ts'));
    expect(queries.match(/groupsKnownOff\(\)/g)?.length).toBeGreaterThanOrEqual(2);
    expect(queries.match(/retryOnMount: false/g)?.length).toBeGreaterThanOrEqual(3);
    expect(queries).toMatch(/noteGroupsOff\(Date\.now\(\)\)/);
  });

  it('shows no money before the API\'s own figures: the confirm and the sections show what was sent', () => {
    const detail = code(join(SRC, 'components', 'groups', 'enrol-view.tsx'));
    expect(detail).toMatch(/totalOf\(time\)/);
  });
});

describe('the tutor\'s roster', () => {
  it('draws a learner as first name, age band and grade and the state of the place, nothing else', () => {
    const source = code(join(SRC, 'components', 'groups', 'tutor-section-detail.tsx'));
    const fields = new Set([...source.matchAll(/\bentry\.(\w+)/g)].map((match) => match[1]));
    const allowed = ['ageBand', 'attendedSessions', 'enrolmentId', 'firstName', 'grade', 'gradeLabel', 'status'];
    expect([...fields].filter((field) => !allowed.includes(field!))).toEqual([]);
    expect(source).not.toMatch(/guardian|family|parent|payment|phone|email|surname/i);
  });
});

describe('the join token (a credential)', () => {
  it('is asked for in one place: the classroom view\'s one mutation, which is never cached', () => {
    expect(offenders(/\bjoinGroupSession\(/, FILES.filter((file) => !file.endsWith('requests.ts')))).toEqual([]);
    const view = code(CLASSROOM_VIEW);
    expect(view.match(/joinGroupSession\(/g)).toHaveLength(1);
    expect(view.match(/useMutation\(/g)).toHaveLength(1);
    expect(view).toMatch(/gcTime: 0/);
    expect(view).toMatch(/join\.reset\(\)/);
  });

  it('is never read by a group file', () => {
    expect(offenders(/\.token\b/)).toEqual([]);
  });
});

describe('the group room is host-centred (D64)', () => {
  it('decides "host only" by the role the API gave the seat, never by the address', () => {
    const view = code(CLASSROOM_VIEW);
    expect(view).toMatch(/const hostOnly = group && isHostOnlySeat\(held\?\.role \?\?/);
    expect(view).toMatch(/hostOnly=\{hostOnly\}/);
    expect(view).toMatch(/hostRef=\{held\.hostRef\}/);
    expect(view).toMatch(/hostRef: ticket\.hostRef/);
    expect(code(join(SRC, 'lib', 'groups', 'room.ts'))).not.toMatch(/presetName|NON_HOST_PRESET/);
  });

  it('draws only the host in a learner\'s or an observer\'s seat, in our own words, and shows no count of anybody else', () => {
    const room = code(ROOM);
    expect(room).toMatch(/hostOnly \? hostOnlyParticipants\(everyone, hostRef\) : everyone/);
    // The host is the participant with the host's seat reference, never a preset name or a display name; everybody else is silenced locally.
    expect(room).toMatch(/silenceOthers\(meeting\.participants\.joined as unknown as JoinedLike, hostRef\)/);
    expect(room).not.toMatch(/presetName/);
    expect(room).toMatch(/name=\{hostOnly \? t\('mobile\.groups\.room\.tutor'\) : participant\.name\}/);
    expect(room).not.toMatch(/\{\s*(others|everyone|joined)[^}]*\.(length|size)\s*\}/);
    expect(room).not.toMatch(/participants\.(active|pinned|waitlisted)|count:/);
    // The unfiltered list is only ever read to be filtered (or, for the host's own seat, drawn).
    expect(room.match(/\beveryone\b/g)?.length).toBeLessThanOrEqual(3);
  });

  it('offers no Report inside a group room and no chat, files or polls anywhere', () => {
    const view = code(CLASSROOM_VIEW);
    expect(view.match(/<ReportLesson/g)).toHaveLength(2);
    expect(view.match(/\{!host && !group \? <ReportLesson/g)).toHaveLength(2);
    expect(offenders(/RealtimeKitUI|realtimekit-react-native-ui|rtk-chat|<Chat|FilePicker|DocumentPicker/)).toEqual([]);
  });

  it('leaves the group room by a screen of its own and never by the lessons\'', () => {
    const view = code(CLASSROOM_VIEW);
    expect(view).toMatch(/if \(group\) router\.replace\(host \? '\/tutor-services\/group-classes' : '\/tutor-directory\/group-enrolments'\)/);
  });
});
