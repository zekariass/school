import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join } from 'node:path';

import { describe, expect, it } from 'vitest';

import { createBody } from './learners';

const createBodyKeys = () => createBody({ firstName: 'A', birthMonth: '1', birthYear: '2020', gradeLevelId: 'g' });

const SRC = join(__dirname, '..', '..');
const ROOTS = [join(SRC, 'lib', 'tutoring'), join(SRC, 'components', 'tutoring'), join(SRC, 'components', 'tutor-directory'), join(SRC, 'components', 'tutor-services'), join(SRC, 'app', 'tutor-services'), join(SRC, 'app', 'tutor-directory')];

function sources(dir: string): string[] {
  return readdirSync(dir).flatMap((name) => {
    const path = join(dir, name);
    if (statSync(path).isDirectory()) return sources(path);
    return /\.(ts|tsx)$/.test(name) && !/\.test\.tsx?$/.test(name) ? [path] : [];
  });
}

const files = ROOTS.flatMap(sources);
const text = (file: string) => readFileSync(file, 'utf8');
const rel = (file: string) => file.slice(SRC.length);
const offenders = (pattern: RegExp) => files.filter((file) => pattern.test(text(file))).map(rel);

describe('tutor marketplace privacy (learners, saved tutors, free times, the tutor\'s own services)', () => {
  it('finds the code', () => {
    expect(files.length).toBeGreaterThan(25);
  });

  it('writes nothing to the phone and logs nothing (a child\'s first name, age and grade live in memory only)', () => {
    expect(offenders(/@\/lib\/storage|async-storage|expo-sqlite|expo-secure-store|expo-file-system|@\/lib\/offline|@\/lib\/db|\bconsole\./)).toEqual([]);
  });

  it('opens no web page, mail or call from a tutor\'s data: the only way out is the system share sheet of the profile link', () => {
    expect(offenders(/Linking|mailto:|tel:|WebBrowser|<WebView/)).toEqual([]);
    expect(files.filter((file) => /import\s*\{[^}]*\bShare\b[^}]*\}\s*from\s*'react-native'/.test(text(file))).map(rel)).toEqual(['/components/tutor-directory/profile-view.tsx']);
  });

  it('keeps every query short-lived and in memory, and every mutation out of the mutation cache', () => {
    const queries = text(join(SRC, 'lib', 'tutoring', 'queries.ts'));
    expect(queries).toMatch(/const MEMORY = \{ gcTime: TUTORING_GC_MS, networkMode: 'online', retry: false \}/);
    const mutations = files.flatMap((file) => [...text(file).matchAll(/useMutation\(\{\s*([^\n]{0,60})/g)].map((match) => `${rel(file)}: ${match[1]}`));
    expect(mutations.length).toBeGreaterThan(8);
    expect(mutations.filter((line) => !/gcTime: 0/.test(line))).toEqual([]);
  });

  it('puts only ids into a route (the tutor id of a profile), never a name, a search, a child or a price', () => {
    const bad: string[] = [];
    for (const file of files.filter((candidate) => candidate.endsWith('.tsx'))) {
      for (const match of text(file).matchAll(/params:\s*\{([^{}]*)\}/g)) {
        for (const entry of match[1]!.split(',')) {
          const name = entry.split(':')[0]!.trim();
          if (name && name !== 'tutorId') bad.push(`${rel(file)} ${name}`);
        }
      }
    }
    expect(bad).toEqual([]);
  });

  it('sends the learner form\'s three fields and nothing else about a child (no surname, photo, school, phone, address)', () => {
    const source = text(join(SRC, 'lib', 'tutoring', 'learners.ts'));
    const body = source.slice(source.indexOf('export function createBody'), source.indexOf('export function draftOf'));
    expect(body.length).toBeGreaterThan(100);
    expect(body).not.toMatch(/surname|lastName|photo|school|phone|address|email/i);
    expect(Object.keys(JSON.parse(JSON.stringify(createBodyKeys())))).toEqual(['kind', 'firstName', 'birthMonth', 'birthYear', 'gradeLevelId']);
  });

  it('never puts a child, a tutor or a price into the title of a screen or a notification', () => {
    expect(offenders(/setOptions\(|Notifications\.|scheduleNotification/)).toEqual([]);
  });

  it('never fetches a large picture in a list (the card photo is a thumbnail through `TutorPhoto`)', () => {
    expect(offenders(/variant=["']MEDIUM["']|useMediaUrl/)).toEqual([]);
  });

  it('reads the saved list in bounded pages', () => {
    const requests = text(join(SRC, 'lib', 'tutoring', 'requests.ts'));
    expect(requests).toMatch(/limit: SAVED_PAGE_SIZE/);
    expect(text(join(SRC, 'lib', 'tutoring', 'keys.ts'))).toMatch(/pagesLoaded >= SAVED_MAX_PAGES/);
  });

  it('is cleared at sign-out with the other private roots', () => {
    const session = text(join(SRC, 'lib', 'session', 'session-provider.tsx'));
    expect(session.match(/clearTutoringMemory\(queryClient\)/g)).toHaveLength(2);
  });

  it('sends an Idempotency-Key only on the three creates', () => {
    const requests = text(join(SRC, 'lib', 'tutoring', 'requests.ts'));
    expect(requests.match(/'Idempotency-Key'/g)).toHaveLength(3);
  });

  it('limits the first-name field to the length the form validates (no silent cut, no longer text accepted)', () => {
    const sheet = text(join(SRC, 'components', 'tutoring', 'learner-sheet.tsx'));
    expect(sheet).toMatch(/maxLength=\{FIRST_NAME_MAX\}/);
  });

  it('offers a tutor\'s services on the home screens of the roles an adult tutor can hold, from the tutor capabilities only', () => {
    for (const screen of [['(guardian)', 'home.tsx'], ['(teacher)', 'classes.tsx']]) {
      expect(text(join(SRC, 'app', screen[0]!, screen[1]!))).toMatch(/<TutorServicesEntry( quiet)? \/>/);
    }
    expect(text(join(SRC, 'components', 'tutor-services', 'entry.tsx'))).toMatch(/showsServicesEntry\(capabilities\.data\)/);
  });

  it('names the zones of the booking sheet at the week shown, not at today', () => {
    const sheet = text(join(SRC, 'components', 'tutoring', 'booking-sheet.tsx'));
    expect(sheet).toMatch(/dayStart\(day \?\? start, zone\)/);
    expect(sheet).not.toMatch(/zoneNote\([^)]*now\)/);
  });
});
